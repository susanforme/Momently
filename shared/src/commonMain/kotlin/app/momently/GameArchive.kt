package app.momently

import app.momently.media.*
import kotlinx.datetime.*

internal data class ArchivePlatform(
    val name: String,
    val games: List<Game>,
    val minutes: Long,
    val holdings: List<GameHolding> = emptyList(),
)

internal data class GameArchive(
    val games: List<Game>,
    val platforms: List<ArchivePlatform>,
    val today: LocalDate,
    val totalMinutes: Long,
    val sessions: List<GameSession>,
) {
    val lastPlayed = sessions.maxOfOrNull { it.date }
    val monthMinutes = sessions.filter { it.date.year == today.year && it.date.month == today.month }
        .sumOf { it.minutes.toLong() }
    val platformCount = platforms.count { it.name.isNotBlank() }
}

internal fun archivePlatformName(name: String): String {
    val normalized = name.trim()
    return when (normalized.lowercase()) {
        "switch", "nintendo switch", "ns" -> "Nintendo Switch"
        "steam" -> GameStore.STEAM.label
        "epic", "epic games", "epic games store", "egs" -> GameStore.EPIC.label
        else -> normalized
    }
}

/** One shelf entry represents one product and can have several store accounts.
 * Its hardware label describes the device, not a second copy of the store counter.
 * Only explicit links connect editions. A session is never added on top of a snapshot.
 */
internal fun gameArchive(game: Game, games: List<Game>, relations: List<GameRelation>, today: LocalDate): GameArchive {
    val group = gameGroup(game.id, games, relations).ifEmpty { listOf(game) }
        .distinctBy { it.id }.sortedByDescending { it.id == game.id }
    val platforms = group.groupBy { version ->
        (version.holdings.firstOrNull()?.item?.store?.label ?: archivePlatformName(version.details.platform)).lowercase()
    }.values.map { editions ->
        val holdings = editions.flatMap { it.holdings }
            .sortedByDescending { it.updatedAt }
            .distinctBy { Triple(it.item.store, it.item.accountId, it.item.externalId) }
        val name = holdings.firstOrNull()?.item?.store?.label ?: archivePlatformName(editions.first().details.platform)
        val counters = holdings.sumOf { it.item.minutes ?: 0L }
        val manual = editions.filter { it.storeMinutes == null }.sumOf { it.manualMinutes }
        ArchivePlatform(name, editions, counters + manual, holdings)
    }.sortedByDescending { it.minutes }
    val sessions = group.flatMap { it.sessions }.filter { it.date <= today }.sortedByDescending { it.date }
    return GameArchive(group, platforms, today, platforms.sumOf { it.minutes }, sessions)
}
