package app.momently.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.momently.db.MomentlyDatabase
import app.momently.media.Game
import app.momently.media.GameDraft
import app.momently.media.GameLibrary
import app.momently.media.GameRelation
import app.momently.media.GameRelationType
import app.momently.media.GameSession
import app.momently.media.GameStatus
import app.momently.media.GameOwnership
import app.momently.media.MediaKind
import app.momently.media.MetadataCandidate
import app.momently.media.PlatformActivity
import app.momently.media.ProviderId
import app.momently.media.PlatformActivitySource
import app.momently.media.PlatformInterval
import app.momently.media.StoreGame
import app.momently.media.StorePreview
import app.momently.media.isValidEventDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.uuid.Uuid

internal class SqlGameLibrary(private val db: MomentlyDatabase) : GameLibrary, PlatformActivitySource {
    // Lifetime counters have no event date. The activity timeline already reads manual sessions.
    private val stores = db.gameHoldingsQueries.storeActivity { game, store, total ->
        val label = if (store == "STEAM") "Steam" else "Epic Games"
        PlatformActivity(game, label, emptyList(), total)
    }.asFlow().mapToList(Dispatchers.IO)

    private val console = db.clientProgressQueries.activity { identity, game, payload ->
        val snapshot = decodeProgress(payload)
        val intervals = snapshot.days.mapNotNull { (day, minutes) ->
            if (minutes <= 0L) null else PlatformInterval("switch-$identity-$day", LocalDate.parse(day), minutes.toInt())
        }
        PlatformActivity(game, snapshot.platform.label, intervals, snapshot.minutes)
    }.asFlow().mapToList(Dispatchers.IO)

    override val platformActivity = stores.combine(console) { store, local -> store + local }
    override val catalog = SqlGameCatalogStore(db)
    private val queries = db.gamesQueries

    private val links = db.gameRelationsQueries
    override val relations = links.visibleGameRelations { source, target, type ->
        GameRelation(source, target, GameRelationType.valueOf(type))
    }.asFlow().mapToList(Dispatchers.IO)

    override suspend fun addPlatform(
        gameId: String, platform: String, edition: String, device: String, ownership: GameOwnership?, priorMinutes: Int,
    ): String =
        withContext(Dispatchers.IO) {
            require(platform.isNotBlank() && priorMinutes >= 0)
            val id = Uuid.random().toString()
            queries.transaction {
                val game = checkNotNull(db.gameCatalogQueries.catalogTarget(gameId).executeAsOneOrNull())
                check(queries.insertGame(game.title, platform.trim(), edition.trim(), GameStatus.BACKLOG.name,
                    priorMinutes.toLong(), null, 0, "", game.developer, game.publisher, game.genre, game.release_date,
                    null, null, device.trim(), ownership?.name, "", id).value == 1L)
                check(links.insertGameRelation(gameId, id, GameRelationType.OTHER_PLATFORM.name).value == 1L)
            }
            id
        }

    override suspend fun addRelation(relation: GameRelation) = changeRelation(relation, add = true)

    override suspend fun removeRelation(relation: GameRelation) = changeRelation(relation, add = false)

    private suspend fun changeRelation(relation: GameRelation, add: Boolean) = withContext(Dispatchers.IO) {
        val (source, target, type) = relation
        links.transaction {
            for (id in listOf(source, target)) {
                check(db.managementQueries.ownerState("GAME", id).executeAsOneOrNull() == false) {
                    "Game no longer available"
                }
            }
            if (add) {
                check(!links.gamePairExists(source, target).executeAsOne()) { "Games already linked" }
                check(links.insertGameRelation(source, target, type.name).value == 1L)
            } else {
                check(links.deleteGameRelation(source, target, type.name).value == 1L) { "Game link changed" }
            }
            // Removing a DLC/edition role must not silently turn it into a duplicate of the base.
            if (type != GameRelationType.OTHER_PLATFORM) checkGameIdentity(source)
        }
    }

    private fun checkGameIdentity(id: String) {
        for (row in db.workIdentityQueries.identities("GAME", id).executeAsList()) {
            db.checkIdentity(MediaKind.GAME, id, ProviderId.valueOf(row.provider), row.external_id)
        }
    }

    override suspend fun previewStoreGames(items: List<StoreGame>) = withContext(Dispatchers.IO) {
        db.transactionWithResult { db.previewHoldings(items) }
    }

    override suspend fun confirmStoreGames(selected: List<StorePreview>) = withContext(Dispatchers.IO) {
        db.transactionWithResult { db.confirmHoldings(selected.toList()) }
    }

    // Observe both sets of tables but read them in one snapshot, avoiding a session × account join.
    override val games = combine(queries.gameList().asFlow(), db.gameHoldingsQueries.allHoldings().asFlow(),
        db.clientProgressQueries.activity().asFlow()) { list, _, counters ->
        val (rows, holdings, minutes) = db.transactionWithResult {
            Triple(list.executeAsList(), db.holdingsByGame(), counters.executeAsList().associate { it.game_id to decodeProgress(it.payload) })
        }
        rows.groupBy { it.gameId }.values.map { group ->
            val item = group.first()
            val accounts = holdings[item.gameId].orEmpty()
            val details = GameDraft(
                title = item.title,
                customTitle = item.custom_title,
                platform = item.platform,
                edition = item.edition,
                status = gameStatus(item.play_status, item.gameId.startsWith("store-") &&
                    accounts.any { it.item.initialStatus == GameStatus.PLAYING }),
                priorMinutes = item.prior_minutes.toInt(),
                rating = item.rating?.toInt(),
                favorite = item.favorite == 1L,
                notes = item.notes,
                developer = item.developer,
                publisher = item.publisher,
                genre = item.genre,
                releaseDate = item.release_date?.let { LocalDate.parse(it) },
                startedOn = item.started_on?.let { LocalDate.parse(it) },
                completedOn = item.completed_on?.let { LocalDate.parse(it) },
                device = item.device, ownership = item.ownership?.let { GameOwnership.valueOf(it) },
            )
            Game(item.gameId, details, group.mapNotNull { row ->
                row.sessionId?.let { id ->
                    GameSession(id, LocalDate.parse(checkNotNull(row.played_on)), checkNotNull(row.minutes).toInt(),
                        row.sessionNote.orEmpty(), row.started_at?.let { LocalTime.parse(it) })
                }
            }, accounts, minutes[item.gameId]?.totalMinutes,
                minutes[item.gameId]?.days.orEmpty().mapKeys { LocalDate.parse(it.key) })
        }
    }.flowOn(Dispatchers.IO)

    override suspend fun saveGame(
        id: String?, game: GameDraft, source: MetadataCandidate?,
    ): String = withContext(Dispatchers.IO) {
        require(source == null || id == null)
        require(game.startedOn?.let { isValidEventDate(it) } != false)
        require(game.completedOn?.let { isValidEventDate(it) } != false)
        val key = id ?: Uuid.random().toString()
        queries.transaction {
            val save = if (id == null) queries::insertGame else queries::editGame
            val status = if (game.status == GameStatus.BACKLOG && key.startsWith("store-") &&
                db.gameHoldingsQueries.hasGameProgress(key).executeAsOne()) MANUAL_BACKLOG else game.status.name
            val count = save(
                game.title.trim(), game.platform.trim(), game.edition.trim(), status,
                game.priorMinutes.toLong(), game.rating?.toLong(), if (game.favorite) 1L else 0L,
                game.notes, game.developer.trim(), game.publisher.trim(), game.genre.trim(),
                game.releaseDate?.toString(), game.startedOn?.toString(), game.completedOn?.toString(),
                game.device.trim(), game.ownership?.name, game.customTitle.trim(), key,
            ).value
            check(count == 1L) { "Game no longer exists" }
            source?.let { db.attachInitialSource(MediaKind.GAME, key, it) }
            if (id != null) checkGameIdentity(key)
        }
        key
    }

    override suspend fun logSession(gameId: String, date: LocalDate, minutes: Int, note: String, startedAt: LocalTime?) =
        withContext(Dispatchers.IO) {
            require(minutes > 0 && isValidEventDate(date))
            queries.transaction {
                queries.insertSession(Uuid.random().toString(), gameId, date.toString(), minutes.toLong(), note, startedAt?.toString())
            }
        }

    override suspend fun editSession(sessionId: String, date: LocalDate, minutes: Int, note: String?, startedAt: LocalTime?) =
        withContext(Dispatchers.IO) {
            require(minutes > 0 && isValidEventDate(date))
            queries.transaction {
                val count = queries.updateGameSession(date.toString(), minutes.toLong(), startedAt?.toString(), sessionId).value
                check(count == 1L) { "Game session no longer exists" }
                if (note != null) check(queries.updateGameSessionNote(note, sessionId).value == 1L)
            }
        }
}
