package app.momently.media

import kotlinx.serialization.Serializable

/** A storefront account is independent of the hardware used to run the game. */
@Serializable
enum class GameStore { STEAM, EPIC }

/** A cumulative counter has no event date. Missing data and an explicit zero are different. */
@Serializable
data class StoreGame(
    val store: GameStore,
    val accountId: String,
    val externalId: String,
    val title: String,
    val minutes: Long? = null,
    val iconUrl: String? = null,
) {
    /** A positive store counter indicates activity, never a dated session or completion. */
    val initialStatus: GameStatus
        get() = if ((minutes ?: 0L) > 0) GameStatus.PLAYING else GameStatus.BACKLOG

    init {
        require(accountId.isNotBlank() && accountId == accountId.trim() && accountId.length <= 256)
        require(title.isNotBlank() && title.length <= 1024)
        require(accountId.none { it.isISOControl() } && title.none { it.isISOControl() })
        require(minutes == null || minutes in 0..UInt.MAX_VALUE.toLong())
        when (store) {
            GameStore.STEAM -> {
                require(externalId.toUIntOrNull()?.takeIf { it > 0u }?.toString() == externalId)
                require(iconUrl == null || (STEAM_ICON.matches(iconUrl) && "/apps/$externalId/" in iconUrl))
            }
            GameStore.EPIC -> require(EPIC_ID.matches(externalId) && (iconUrl == null || isEpicArtwork(iconUrl)))
        }
    }
}

// Only accept public CDN files without query strings, signatures or path traversal.
private val EPIC_ARTWORK = Regex(
    "https://cdn[12][.]epicgames[.]com/(?:[A-Za-z0-9_-]+/){1,8}[A-Za-z0-9_.-]+[.](?:jpg|jpeg|png|JPG|JPEG|PNG)",
)

fun isEpicArtwork(address: String) = address.length <= 2048 && EPIC_ARTWORK.matches(address)

private val EPIC_ID = Regex("[A-Za-z0-9._-]{1,160}:[A-Za-z0-9._-]{1,160}")
private val STEAM_ICON = Regex(
    "https://(?:media[.]steampowered[.]com|(?:cdn[.]cloudflare|shared[.]fastly)[.]steamstatic[.]com)" +
        "/steamcommunity/public/images/apps/[0-9]+/[0-9a-fA-F]{40}[.]jpg",
)

@Serializable
data class GameHolding(val item: StoreGame, val updatedAt: Long) {
    init { require(updatedAt > 0) }
}

enum class StoreAction { ADD, UPDATE, UNCHANGED, REVIEW, TRASHED }

/** Keep the reviewed snapshot, so confirming a stale selection can fail atomically. */
data class StorePreview(
    val item: StoreGame,
    val action: StoreAction,
    val gameId: String?,
    val previous: GameHolding?,
    val localTitle: String?,
    val manualMinutes: Long,
    val ambiguous: Boolean = false,
) {
    val previousMinutes: Long? get() = previous?.item?.minutes
    val selectedByDefault: Boolean get() = action == StoreAction.ADD || action == StoreAction.UPDATE
    val canConfirm: Boolean get() = selectedByDefault || (action == StoreAction.REVIEW && !ambiguous)
}

/** Only explicit links define a work. Keep DLC and remakes out of its playtime. */
fun gameGroup(gameId: String, games: List<Game>, relations: List<GameRelation>): List<Game> {
    val visible = games.associateBy { it.id }
    if (gameId !in visible) return emptyList()
    val neighbors = mutableMapOf<String, MutableList<String>>()
    for ((from, to, type) in relations) {
        if (type != GameRelationType.OTHER_PLATFORM && type != GameRelationType.EDITION_OF) continue
        if (from !in visible || to !in visible) continue
        neighbors.getOrPut(from) { mutableListOf() }.add(to)
        neighbors.getOrPut(to) { mutableListOf() }.add(from)
    }
    val seen = mutableSetOf(gameId)
    val queue = ArrayDeque<String>()
    queue.add(gameId)
    while (queue.isNotEmpty()) {
        for (id in neighbors[queue.removeFirst()].orEmpty()) if (seen.add(id)) queue.add(id)
    }
    return games.filter { it.id in seen }
}
