package app.momently

import app.momently.media.*
import kotlinx.datetime.*
import kotlin.math.roundToLong

internal enum class StatsSpan { Week, Month, Year, All }

internal val ActivityPeriod.span: StatsSpan get() = when {
    week != null -> StatsSpan.Week
    month != null -> StatsSpan.Month
    year != null -> StatsSpan.Year
    else -> StatsSpan.All
}

internal fun LocalDate.periodFor(span: StatsSpan) = when (span) {
    StatsSpan.Week -> isoWeek().let { ActivityPeriod(it.year, week = it) }
    StatsSpan.Month -> ActivityPeriod(year, month.ordinal + 1)
    StatsSpan.Year -> ActivityPeriod(year)
    StatsSpan.All -> ActivityPeriod()
}

internal fun ActivityPeriod.anchor(today: LocalDate): LocalDate = when {
    includes(today) -> today
    week != null -> week.monday.plus(3, DateTimeUnit.DAY)
    year != null -> LocalDate(year, month ?: 12, 1).plus(1, DateTimeUnit.MONTH).minus(1, DateTimeUnit.DAY)
    else -> today
}

private fun ActivityPeriod.previous(today: LocalDate): ActivityPeriod? {
    val date = anchor(today)
    return when (span) {
        StatsSpan.Week -> date.minus(7, DateTimeUnit.DAY)
        StatsSpan.Month -> date.minus(1, DateTimeUnit.MONTH)
        StatsSpan.Year -> date.minus(1, DateTimeUnit.YEAR)
        StatsSpan.All -> return null
    }.periodFor(span)
}

internal data class StatsBucket(val period: ActivityPeriod, val count: Int, val minutes: Long)

internal data class StatsWork(
    val work: MediaRef, val hit: MediaHit, val count: Int, val minutes: Long,
    val editions: Map<String, Int>, val latest: LocalDate?,
)

internal data class DashboardData(
    val summary: ActivitySummary,
    val comparison: Long?,
    val months: List<StatsBucket>,
    val activity: Map<LocalDate, Int>,
    val favorites: List<StatsWork>,
    val recent: List<StatsWork>,
    val dates: List<LocalDate>,
    val anchor: LocalDate,
) {
    val hasUndated get() = summary.undated > 0
    val durations get() = summary.durations
    val unknownCount get() = summary.unknownCount
    val total get() = summary.totalMinutes
    val count = summary.counts.values.sum()
    val games = summary.works.count { it.first.kind == MediaKind.GAME }
}

/** The store's lifetime counter, prior minutes and resume markers are never interval events.
 * For completed viewings, prefer the watched cut over the catalog running time.
 */
internal fun dashboardData(
    ledger: ActivityLedger, runtimes: Map<MediaRef, Int>, period: ActivityPeriod, today: LocalDate,
): DashboardData {
    val groups = ledger.groups
    val summary = activitySummary(groups, period, baselines = ledger.baselines, runtimes = runtimes)
    val entries = summary.days.flatMap { it.value }
    val total = summary.totalMinutes
    val previous = period.previous(today)
    val before = if (previous == null) 0L else groups.sumOf { (date, rows) ->
        if (previous.includes(date)) rows.sumOf { it.durationMinutes(runtimes) ?: 0L } else 0L
    }
    val comparison = if (before > 0L && total > 0L) ((total - before) * 100.0 / before).roundToLong() else null
    val works = entries.groupBy { it.work }.map { (ref, list) ->
        val chosen = list.firstOrNull { it.hit.favorite } ?: list.first()
        StatsWork(ref, chosen.hit, list.size, list.sumOf { it.durationMinutes(runtimes) ?: 0L },
            list.mapNotNull { it.edition }.groupingBy { it }.eachCount(), list.first().date)
    }
    val favorites = works.filter { it.hit.favorite }.sortedWith(
        compareByDescending<StatsWork> { it.minutes }.thenByDescending { it.count }.thenBy { it.hit.title }
            .thenBy { it.work.id }.thenBy { it.work.kind }
    ).take(2)
    val anchor = period.anchor(today)
    val monthGroups = groups.filter { it.key != null }.groupBy { it.key!!.periodFor(StatsSpan.Month) }
    val months = (5 downTo 0).map { offset ->
        val range = anchor.minus(offset, DateTimeUnit.MONTH).periodFor(StatsSpan.Month)
        val days = monthGroups[range].orEmpty()
        StatsBucket(range, days.sumOf { it.value.size }, days.sumOf { it.value.sumOf { row -> row.durationMinutes(runtimes) ?: 0L } })
    }
    val activity = groups.mapNotNull { day -> day.key?.let { it to day.value.size } }.toMap()
    return DashboardData(summary, comparison,
        months, activity, favorites, works.take(6), activity.keys.toList(), anchor)
}
