package app.momently

import app.momently.media.*
import kotlinx.datetime.*
import kotlin.math.roundToLong

internal val playSessionOrder = compareBy<GameSession>({ it.date }, { it.startedAt })

internal fun GameSession.dateLabel(short: Boolean = false): String {
    val day = if (short) date.toString().takeLast(5) else date.toString()
    return listOfNotNull(day, startedAt?.toString()?.take(5)).joinToString(" ")
}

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
    val latestSession = sessions.firstOrNull()
    // The device total for a day already includes a session that the user annotated locally.
    val dailyMinutes = buildMap<LocalDate, Long> {
        for (game in games) {
            val days = game.sessions.groupingBy { it.date }.fold(0L) { sum, event -> sum + event.minutes }.toMutableMap()
            for ((date, amount) in game.consoleDays) if (amount > 0) days[date] = amount
            for ((date, amount) in days) if (date <= today) put(date, (get(date) ?: 0L) + amount)
        }
    }
    val lastPlayed = dailyMinutes.keys.maxOrNull()
    val monthMinutes = dailyMinutes.filterKeys { it.year == today.year && it.month == today.month }.values.sum()
    val monthlyChange: Long? = run {
        val previous = today.minus(1, DateTimeUnit.MONTH)
        val lastMonth = dailyMinutes.filterKeys { it.year == previous.year && it.month == previous.month }.values.sum()
        if (lastMonth == 0L) null else ((monthMinutes - lastMonth) * 100.0 / lastMonth).roundToLong()
    }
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
    return gameArchive(group, today)
}

internal fun gameArchive(group: List<Game>, today: LocalDate): GameArchive {
    val platforms = group.groupBy { version ->
        (version.holdings.firstOrNull()?.item?.store?.label ?: archivePlatformName(version.details.platform)).lowercase()
    }.values.map { editions ->
        val holdings = editions.flatMap { it.holdings }
            .sortedByDescending { it.updatedAt }
            .distinctBy { Triple(it.item.store, it.item.accountId, it.item.externalId) }
        val name = holdings.firstOrNull()?.item?.store?.label ?: archivePlatformName(editions.first().details.platform)
        val counters = holdings.sumOf { it.item.minutes ?: 0L }
        val manual = editions.filter { it.storeMinutes == null }.sumOf { it.totalMinutes }
        ArchivePlatform(name, editions, counters + manual, holdings)
    }.sortedByDescending { it.minutes }
    val sessions = group.flatMap { it.sessions }.filter { it.date <= today }.sortedWith(playSessionOrder.reversed())
    return GameArchive(group, platforms, today, platforms.sumOf { it.minutes }, sessions)
}
