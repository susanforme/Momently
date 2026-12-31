package app.momently.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.momently.db.MomentlyDatabase
import app.momently.media.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json
import okio.ByteString.Companion.encodeUtf8

val EnrichmentStore.clientProgress: ClientProgressStore? get() = (this as? SqlEnrichment)?.clientProgress

// The key contains no title, translated name, path or local database row number.
val PlatformSnapshot.identity: String get() =
    listOf(platform.name, origin, accountId, externalId).joinToString("\u0000").encodeUtf8().sha256().hex()

internal fun decodeProgress(text: String) = Json.decodeFromString(PlatformSnapshot.serializer(), text)
private fun PlatformSnapshot.encode() = Json.encodeToString(PlatformSnapshot.serializer(), this)

internal fun MomentlyDatabase.writeProgress(gameId: String, snapshot: PlatformSnapshot) {
    snapshot.validate()
    val text = snapshot.encode()
    require(text.length <= 16 * 1024 * 1024)
    clientProgressQueries.putRecord(snapshot.identity, gameId, snapshot.platform.name, snapshot.totalMinutes, text)
}

@ConsistentCopyVisibility
data class ProgressOwner internal constructor(
    val id: String, val title: String, val platform: String, val edition: String,
    internal val steam: String?, internal val products: Set<Pair<GameStore, String>>,
)

@ConsistentCopyVisibility
data class ProgressChange internal constructor(
    val snapshot: PlatformSnapshot, val owner: ProgressOwner?, val previous: PlatformSnapshot?,
    val blocked: Boolean, val suggested: ProgressOwner?,
) {
    val changed get() = !blocked && snapshot != previous
    val added get() = snapshot.awards.count { it.unlocked } - previous?.awards.orEmpty().count { it.unlocked }
}

class ProgressReview internal constructor(
    internal val input: List<PlatformSnapshot>, val rows: List<ProgressChange>, val owners: List<ProgressOwner>,
) {
    fun canLink(row: ProgressChange, owner: ProgressOwner): Boolean {
        if (row.blocked || row.owner != null) return false
        val item = row.snapshot
        if (item.platform == PlatformSource.STEAM) {
            return owner.steam == null && owner.products.isEmpty()
        }
        if (item.platform == PlatformSource.SWITCH && owner.products.isNotEmpty()) return false
        return true
    }
}

class ClientProgressStore internal constructor(private val db: MomentlyDatabase) {
    private val queries = db.clientProgressQueries

    fun observe(gameId: String): Flow<List<PlatformSnapshot>> =
        queries.forGame(gameId) { _, payload -> decodeProgress(payload) }.asFlow().mapToList(Dispatchers.IO)

    suspend fun remove(gameId: String, item: PlatformSnapshot) = withContext(Dispatchers.IO) {
        if (queries.removeRecord(item.identity, gameId, item.encode()).value != 1L) throw ImportChangedException()
    }

    suspend fun review(input: List<PlatformSnapshot>): ProgressReview = withContext(Dispatchers.IO) {
        require(input.size <= 20_000)
        input.forEach { it.validate() }
        db.transactionWithResult { plan(input.distinct()) }
    }

    private fun plan(input: List<PlatformSnapshot>): ProgressReview {
        val saved = queries.allRecords().executeAsList().associateBy { it.identity }
        val holdings = db.holdingsByGame()
        val games = queries.owners().executeAsList()
        val owners = games.associate { game ->
            game.id to ProgressOwner(game.id, game.custom_title.ifBlank { game.title }, game.platform,
                game.edition, game.steam, holdings[game.id].orEmpty().map { it.item.store to it.item.externalId }.toSet())
        }
        val trash = games.filter { it.trashed_at != null }.mapTo(mutableSetOf()) { it.id }
        val available = owners.values.filterNot { it.id in trash }
        val titles = available.groupBy { it.title.lowercase().trim() }
        val byProduct = owners.values.flatMap { owner ->
            (owner.products + listOfNotNull(owner.steam?.let { GameStore.STEAM to it })).map { it to owner }
        }.groupBy({ it.first }, { it.second })
        val rows = input.groupBy { it.identity }.map { (key, items) ->
            val item = items.first()
            val existing = saved[key]
            val before = existing?.let { decodeProgress(it.payload) }
            val product = when (item.platform) {
                PlatformSource.STEAM -> GameStore.STEAM to item.externalId
                PlatformSource.EPIC -> item.holdingId?.let { GameStore.EPIC to it }
                else -> null
            }
            val matches = product?.let { byProduct[it] }.orEmpty()
            val owner = existing?.let { owners[it.game_id] } ?: matches.singleOrNull()
                ?: owners["client-$key"]
            val conflict = items.size > 1 || owner?.id in trash || matches.size > 1 ||
                (matches.isNotEmpty() && owner !in matches) ||
                (item.platform == PlatformSource.STEAM && owner != null &&
                    (owner.steam != null && owner.steam != item.externalId ||
                        owner.products.any { it != product } || matches.isEmpty()))
            val suggestion = if (owner == null) titles[item.title.lowercase().trim()]?.singleOrNull() else null
            ProgressChange(item.mergePrior(before), owner, before, conflict, suggestion)
        }
        return ProgressReview(input, rows, available)
    }

    /** A null destination explicitly creates a separate edition. No title-only auto-merge. */
    suspend fun confirm(review: ProgressReview, choices: Map<String, String?>): List<String> =
        withContext(Dispatchers.IO) {
            require(choices.isNotEmpty())
            val context = currentCoroutineContext()
            db.transactionWithResult {
                val current = plan(review.input)
                if (review.rows != current.rows) throw ImportChangedException()
                val byKey = current.rows.associateBy { it.snapshot.identity }
                val owners = current.owners.associateBy { it.id }
                val reviewed = review.owners.associateBy { it.id }
                val taken = queries.activity().executeAsList().mapTo(mutableSetOf()) { it.game_id }
                val attached = mutableSetOf<String>()
                val steamOwners = mutableMapOf<String, String>()
                choices.map { (key, target) ->
                    context.ensureActive()
                    val row = byKey.getValue(key)
                    require(row.changed)
                    val item = row.snapshot
                    val shared = if (item.platform == PlatformSource.STEAM) steamOwners[item.externalId] else null
                    val id = if (shared != null) {
                        require(target == null || target == shared)
                        shared
                    } else if (row.owner != null) {
                        require(row.owner.id == target)
                        row.owner.id
                    } else if (target != null) {
                        val owner = owners[target] ?: throw ImportChangedException()
                        if (owner != reviewed[target] || !current.canLink(row, owner)) throw ImportChangedException()
                        if (item.platform == PlatformSource.STEAM) {
                            require(attached.add(target))
                            db.attachInitialSource(MediaKind.GAME, target, requireNotNull(GamePage.Steam.resolve(item.externalId)))
                        }
                        target
                    } else create(item)
                    if (item.platform == PlatformSource.SWITCH && row.previous == null && !taken.add(id))
                        throw ImportChangedException()
                    if (item.platform == PlatformSource.STEAM) steamOwners[item.externalId] = id
                    db.writeProgress(id, item)
                    id
                }
            }
        }

    private fun create(item: PlatformSnapshot): String {
        val id = if (item.platform == PlatformSource.STEAM)
            StoreGame(GameStore.STEAM, item.accountId, item.externalId, item.title).entryId()
        else "client-" + item.identity
        if (db.managementQueries.ownerState("GAME", id).executeAsOneOrNull() != null) throw ImportChangedException()
        val played = (item.totalMinutes ?: 0) > 0 || item.awards.any { it.unlocked }
        db.gamesQueries.insertGame(item.title, item.platform.label, "", if (played) "PLAYING" else "BACKLOG",
            0, null, 0, "", "", "", "", null, null, null, "", null, "", id)
        if (item.platform == PlatformSource.STEAM)
            db.attachInitialSource(MediaKind.GAME, id, requireNotNull(GamePage.Steam.resolve(item.externalId)))
        return id
    }
}
