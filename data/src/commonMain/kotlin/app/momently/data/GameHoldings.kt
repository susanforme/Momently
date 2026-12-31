package app.momently.data

import app.momently.db.MomentlyDatabase
import app.momently.media.GameHolding
import app.momently.media.GamePage
import app.momently.media.GameStatus
import app.momently.media.GameStore
import app.momently.media.ImportChangedException
import app.momently.media.MediaKind
import app.momently.media.StoreAction
import app.momently.media.StoreGame
import app.momently.media.StorePreview
import kotlin.time.Clock
import okio.ByteString.Companion.encodeUtf8

// Persist this distinction with the status itself so manual resets also survive journal merges.
internal const val MANUAL_BACKLOG = "MANUAL_BACKLOG"

internal fun gameStatus(stored: String, playedOnStore: Boolean): GameStatus = when {
    stored == MANUAL_BACKLOG -> GameStatus.BACKLOG
    stored == GameStatus.BACKLOG.name && playedOnStore -> GameStatus.PLAYING
    else -> GameStatus.valueOf(stored)
}

internal val StoreGame.key get() = Triple(store, accountId, externalId)
private val StoreGame.product get() = store to externalId

internal fun MomentlyDatabase.holdingsByGame(): Map<String, List<GameHolding>> =
    gameHoldingsQueries.allHoldings { id, store, account, external, title, minutes, icon, updated ->
        id to GameHolding(StoreGame(GameStore.valueOf(store), account, external, title, minutes, icon), updated)
    }.executeAsList().groupBy({ it.first }, { it.second })

internal fun MomentlyDatabase.insertHolding(gameId: String, holding: GameHolding) = with(holding.item) {
    check(gameHoldingsQueries.insertHolding(
        gameId, store.name, accountId, externalId, title, minutes, iconUrl, holding.updatedAt,
    ).value == 1L)
}

// Use the same work entry on independent devices importing the same storefront product.
// Hardware, account names and localized titles do not participate in the identifier.
internal fun StoreGame.entryId() = "store-" + "momently:$store:$externalId".encodeUtf8().sha256().hex()

/** Read once per batch, including inactive owners. A private or missing listing never implies deletion. */
internal fun MomentlyDatabase.previewHoldings(items: List<StoreGame>): List<StorePreview> {
    if (items.isEmpty()) return emptyList()
    val accounts = holdingsByGame()
    val owners = gameHoldingsQueries.storeOwners().executeAsList()
    val ownersById = owners.associateBy { it.id }
    val matches = mutableMapOf<Pair<GameStore, String>, MutableSet<String>>()
    for (row in owners) {
        row.external_id?.let { matches.getOrPut(GameStore.STEAM to it) { mutableSetOf() }.add(row.id) }
    }
    val byAccount = mutableMapOf<Triple<GameStore, String, String>, Pair<String, GameHolding>>()
    for ((id, holdings) in accounts) {
        for (holding in holdings) {
            matches.getOrPut(holding.item.product) { mutableSetOf() }.add(id)
            byAccount[holding.item.key] = id to holding
        }
    }
    return items.groupBy { it.key }.values.map { rows ->
        val item = rows.first()
        val prior = byAccount[item.key]
        val candidates = matches[item.product].orEmpty()
        val id = prior?.first ?: candidates.singleOrNull()
        val owner = id?.let { ownersById.getValue(it) }
        val previous = prior?.second
        val existing = previous?.item
        val manual = (owner?.prior_minutes ?: 0) + (owner?.played ?: 0)
        val ambiguous = rows.any { it != item } || (prior == null && candidates.size > 1) ||
            accounts[id].orEmpty().any { it.item.product != item.product } ||
            (item.store == GameStore.STEAM && owner?.external_id != null && owner.external_id != item.externalId)
        val currentMinutes = item.minutes
        val oldMinutes = existing?.minutes
        val action = when {
            ambiguous -> StoreAction.REVIEW
            owner == null -> StoreAction.ADD
            owner.trashed_at != null -> StoreAction.TRASHED
            item.snapshot(existing) == existing -> StoreAction.UNCHANGED
            currentMinutes != null && oldMinutes != null && currentMinutes < oldMinutes -> StoreAction.REVIEW
            currentMinutes != null && oldMinutes == null && manual > 0 -> StoreAction.REVIEW
            prior == null && (owner.platform.isNotBlank() || owner.edition.isNotBlank()) -> StoreAction.REVIEW
            else -> StoreAction.UPDATE
        }
        StorePreview(item, action, id, previous, owner?.title, manual, ambiguous)
    }
}

private fun StoreGame.snapshot(previous: StoreGame?) = copy(
    minutes = minutes ?: previous?.minutes,
    iconUrl = iconUrl ?: previous?.iconUrl,
)

/** The plan must be re-read and written in the same transaction. */
internal fun MomentlyDatabase.confirmHoldings(selected: List<StorePreview>): List<String> {
    require(selected.all { it.canConfirm })
    if (previewHoldings(selected.map { it.item }) != selected) throw ImportChangedException()
    val now = Clock.System.now().toEpochMilliseconds()
    val created = mutableSetOf<String>()
    return selected.map { row ->
        val item = row.item.snapshot(row.previous?.item)
        val id = row.gameId ?: item.entryId()
        val inserting = row.gameId == null && created.add(id)
        if (inserting) {
            gamesQueries.insertGame(item.title, "", "", item.initialStatus.name, 0, null, 0, "", "", "", "", null, null, null, "", null, "", id)
            if (item.store == GameStore.STEAM) {
                attachInitialSource(MediaKind.GAME, id, requireNotNull(GamePage.Steam.resolve(item.externalId)))
            }
        }
        if (!inserting && item.initialStatus == GameStatus.PLAYING && id.startsWith("store-")) {
            gameHoldingsQueries.promoteStoreBacklog(id)
        }
        if (row.previous == null) {
            insertHolding(id, GameHolding(item, now))
        } else {
            check(gameHoldingsQueries.updateHolding(
                item.title, item.minutes, item.iconUrl, now, id, item.store.name, item.accountId, item.externalId,
            ).value == 1L)
        }
        id
    }
}
