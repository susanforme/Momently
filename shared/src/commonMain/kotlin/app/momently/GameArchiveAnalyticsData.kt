package app.momently

import kotlinx.datetime.*

internal enum class ArchiveTrend { Week, Month, All }

internal data class ArchiveBucket(val start: LocalDate, val end: LocalDate, val minutes: Long)

internal data class ArchiveSessionStats(
    val days: Map<LocalDate, Long>,
    val averageMinutes: Long?,
    val complete: Boolean,
)

/** Store totals can overlap local notes. Neither those counters nor prior time can be dated. */
internal fun GameArchive.sessionStats(): ArchiveSessionStats {
    val days = sessions.groupingBy { it.date }.fold(0L) { sum, session -> sum + session.minutes }
    val complete = games.all { it.details.priorMinutes == 0 && it.holdings.isEmpty() } &&
        sessions.size == games.sumOf { it.sessions.size } && days.values.sum() == totalMinutes
    val average = if (complete && sessions.isNotEmpty()) {
        (totalMinutes + sessions.size / 2) / sessions.size
    } else null
    return ArchiveSessionStats(days, average, complete)
}

/** Calendar weeks start on Monday. All-time charts coarsen to years to bound empty spans. */
internal fun ArchiveSessionStats.buckets(today: LocalDate, trend: ArchiveTrend): List<ArchiveBucket> {
    val thisMonth = LocalDate(today.year, today.month, 1)
    val oldest = days.keys.minOrNull() ?: today
    val firstMonth = LocalDate(oldest.year, oldest.month, 1)
    val starts = when (trend) {
        ArchiveTrend.Week -> (5 downTo 0).map { today.isoWeek().monday.minus(it, DateTimeUnit.WEEK) }
        ArchiveTrend.Month -> (5 downTo 0).map { thisMonth.minus(it, DateTimeUnit.MONTH) }
        ArchiveTrend.All -> {
            val months = firstMonth.monthsUntil(thisMonth)
            if (months < 12) (months downTo 0).map { thisMonth.minus(it, DateTimeUnit.MONTH) }
            else {
                val step = (today.year - oldest.year) / 12 + 1
                (oldest.year..today.year step step).map { LocalDate(it, 1, 1) }
            }
        }
    }
    val totals = LongArray(starts.size)
    for ((date, minutes) in days) {
        if (date > today) continue
        val match = starts.binarySearch(date)
        val index = if (match < 0) -match - 2 else match
        if (index >= 0) totals[index] += minutes
    }
    return starts.mapIndexed { index, date ->
        ArchiveBucket(date, starts.getOrNull(index + 1)?.minus(1, DateTimeUnit.DAY) ?: today, totals[index])
    }
}
