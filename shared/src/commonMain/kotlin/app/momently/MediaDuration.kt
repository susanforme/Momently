package app.momently

import androidx.compose.runtime.Composable
import app.momently.resources.*
import org.jetbrains.compose.resources.stringResource

internal enum class DurationStyle { Standard, Compact, Poster, Exact }

/** Media time is stored in whole minutes. Round only the final total, never individual events. */
@Composable
internal fun mediaDuration(minutes: Long?, style: DurationStyle = DurationStyle.Standard): String {
    val compact = style == DurationStyle.Compact || style == DurationStyle.Poster
    if (minutes == null || minutes < 0) return if (compact) "—" else stringResource(Res.string.duration_unknown)
    if (minutes < 60L) return stringResource(
        if (compact) Res.string.duration_short_minutes else Res.string.duration_minutes, minutes.toString(),
    )
    if (style == DurationStyle.Exact) {
        val hours = (minutes / 60).toString()
        val remainder = minutes % 60
        return if (remainder == 0L) stringResource(Res.string.duration_hours, hours)
        else stringResource(Res.string.duration_hours_minutes, hours, remainder.toString())
    }
    // Six minutes per tenth. Integer arithmetic avoids floating-point drift for long histories.
    val tenths = minutes / 6 + if (minutes % 6 >= 3) 1 else 0
    val amount = "${tenths / 10}.${tenths % 10}"
    return stringResource(when (style) {
        DurationStyle.Poster -> Res.string.duration_poster_hours
        DurationStyle.Compact -> Res.string.duration_short_hours
        else -> Res.string.duration_hours
    }, amount)
}

/** Server positions are in 100 ns ticks. Preserve sub-minute differences in sync and restore reviews. */
@Composable
internal fun comparisonTime(value: Long): String {
    val ticksPerSecond = 10_000_000L
    val seconds = value / ticksPerSecond
    val minutes = seconds / 60
    val fraction = (value % ticksPerSecond).toString().padStart(7, '0').trimEnd('0')
    val remainder = seconds % 60
    if (fraction.isEmpty() && remainder == 0L) return mediaDuration(minutes, DurationStyle.Exact)
    val secondText = if (fraction.isEmpty()) remainder.toString() else "$remainder.$fraction"
    return if (minutes == 0L) stringResource(Res.string.duration_seconds, secondText)
    else stringResource(Res.string.comparison_time, mediaDuration(minutes, DurationStyle.Exact), secondText)
}
