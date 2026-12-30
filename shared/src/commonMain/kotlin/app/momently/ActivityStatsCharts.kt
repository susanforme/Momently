package app.momently

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.momently.media.MediaKind
import app.momently.resources.*
import kotlinx.datetime.*
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

@Composable
internal fun StatsDistribution(data: DashboardData, modifier: Modifier, select: (MediaKind) -> Unit) {
    val time = data.total > 0 || data.count == 0
    val total = if (time) data.total else data.count.toLong()
    val values = listOf(MediaKind.GAME, MediaKind.SERIES, MediaKind.MOVIE, MediaKind.MUSIC)
    fun amount(kind: MediaKind): Long = if (time) data.durations[kind] ?: 0L else data.summary.counts[kind]?.toLong() ?: 0L
    val ratios = values.map { amount(it).toFloat() / total.coerceAtLeast(1) }
    val colors = MaterialTheme.colorScheme
    val paints = listOf(colors.primary, colors.onSurfaceVariant, colors.secondary, colors.outlineVariant)
    StatsPanel(stringResource(if (time) Res.string.overview_breakdown else Res.string.overview_count_breakdown),
        modifier.testTag("overviewDistribution")) {
        val compact = LocalShellCompact.current
        val huge = layoutFontScale > 1.25f
        FlowRow(Modifier.fillMaxWidth().heightIn(min = if (compact) 112.dp else 160.dp),
            maxItemsInEachRow = if (huge) 1 else 2, verticalArrangement = Arrangement.Center,
            horizontalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 16.dp),
            itemVerticalAlignment = Alignment.CenterVertically) {
            val diameter = if (compact) 112.dp else 144.dp
            Box(Modifier.size(diameter).testTag("overviewRing"), contentAlignment = Alignment.Center) {
                // The Stitch SVG has a radius of 46 and a 14-unit stroke in a 120-unit view box.
                Canvas(Modifier.fillMaxSize().padding(diameter * (14f / 120f))) {
                    val style = Stroke(size.minDimension * (14f / 92f))
                    drawCircle(colors.surfaceContainerLow, style = style)
                    var start = -90f
                    for ((index, fraction) in ratios.withIndex()) {
                        val sweep = fraction * 360f
                        if (sweep > 0f) drawArc(paints[index], start, sweep, useCenter = false, style = style)
                        start += sweep
                    }
                }
                if (!huge) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(if (time) mediaDuration(total, DurationStyle.Compact) else total.toString(),
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(if (time) Res.string.overview_total else Res.string.overview_entries),
                        color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                }
            }
            Column(Modifier.weight(1f)) {
                for ((index, kind) in values.withIndex()) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 28.dp)
                        .testTag("overviewShare-" + kind.name).clickable(role = Role.Button) { select(kind) },
                        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(if (compact) 8.dp else 10.dp).background(paints[index], androidx.compose.foundation.shape.CircleShape))
                        Text(kind.label(), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        val value = amount(kind)
                        val missing = time && value == 0L && kind in data.summary.counts
                        if (missing) {
                            Text(mediaDuration(null), style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace)
                        } else {
                            val percent = (ratios[index] * 100).roundToInt()
                            val share = if (total == 0L) "—" else "$percent%"
                            val amountText = if (time) mediaDuration(value, DurationStyle.Compact) else value.toString()
                            if (compact) Text("$share · $amountText", style = MaterialTheme.typography.labelMedium,
                                fontFamily = FontFamily.Monospace)
                            else {
                                Text(share, Modifier.padding(end = 6.dp), style = MaterialTheme.typography.labelMedium,
                                    color = colors.onSurfaceVariant, fontFamily = FontFamily.Monospace)
                                Text(amountText, style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun StatsTrend(data: DashboardData, modifier: Modifier, select: (ActivityPeriod) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val time = data.months.any { it.minutes > 0L }
    fun value(point: StatsBucket) = if (time) point.minutes else point.count.toLong()
    val compact = LocalShellCompact.current
    val axis = !compact && layoutFontScale <= 1.2f
    val maximum = data.months.maxOf(::value).coerceAtLeast(1)
    val step = when {
        time && maximum > 600 -> 600L
        time && maximum > 60 -> 120L
        maximum > 10 -> 10L
        else -> 2L
    }
    val peak = if (axis) ((maximum - 1) / step + 1) * step else maximum
    val trendLabel = stringResource(Res.string.overview_trend_hint, data.months.last().period.overviewLabel())
    StatsPanel(stringResource(if (time) Res.string.overview_trend else Res.string.overview_count_trend),
        modifier.testTag("overviewTrend")) {
        Row(Modifier.fillMaxWidth().semantics { contentDescription = trendLabel }
            .height(if (compact) 144.dp else 160.dp).testTag("overviewPlot")
            .drawBehind { drawLine(colors.outlineVariant, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx()) }
            .padding(bottom = if (compact) 8.dp else 4.dp),
            horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 8.dp)) {
            if (axis) Column(Modifier.fillMaxHeight().padding(top = 20.dp, bottom = 18.dp).testTag("overviewScale"),
                verticalArrangement = Arrangement.SpaceBetween) {
                for (tick in listOf(peak, peak / 2, 0L)) Text(
                    if (time) mediaDuration(tick, DurationStyle.Compact) else tick.toString(),
                    style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, color = colors.onSurfaceVariant)
            }
            for ((index, point) in data.months.withIndex()) {
                val last = index == data.months.lastIndex
                val number = value(point)
                val label = if (time) mediaDuration(number.takeUnless { it == 0L && point.count > 0 }, DurationStyle.Compact) else number.toString()
                val name = point.period.overviewLabel() + " · " + label
                Column(Modifier.weight(1f).fillMaxHeight().testTag("overviewBar-$index")
                    .semantics { contentDescription = name }.clickable(role = Role.Button) { select(point.period) },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Column(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Spacer(Modifier.weight((peak - number).toFloat().coerceAtLeast(.001f)))
                        Box(Modifier.height(24.dp), contentAlignment = Alignment.Center) {
                            if (last) Text(label, Modifier.background(colors.primary, MaterialTheme.shapes.small).padding(horizontal = if (compact) 4.dp else 8.dp, vertical = 2.dp),
                                maxLines = 1, color = colors.onPrimary, style = MaterialTheme.typography.labelSmall)
                        }
                        Box(Modifier.widthIn(max = if (compact) 20.dp else 28.dp).fillMaxWidth().weight(number.toFloat().coerceAtLeast(.001f))
                            .background(if (last && number > 0L) colors.primary else colors.surfaceVariant,
                                RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp)))
                    }
                    Text(stringResource(Res.string.overview_short_month, checkNotNull(point.period.month)),
                        style = MaterialTheme.typography.labelSmall, fontWeight = if (last) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (last) colors.onSurface else colors.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
internal fun StatsCalendar(data: DashboardData, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val lastMonday = data.anchor.isoWeek().monday
    val weeks = 26
    val first = lastMonday.minus(weeks - 1, DateTimeUnit.WEEK)
    val days = (0 until weeks * 7).map { first.plus(it, DateTimeUnit.DAY) }
    val counts = days.map { data.activity[it] ?: 0 }
    val peak = counts.maxOrNull()?.coerceAtLeast(1) ?: 1
    val description = stringResource(Res.string.overview_days, counts.count { it > 0 })
    StatsPanel(stringResource(Res.string.overview_active), modifier.testTag("overviewCalendar")) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val labels = stringResource(Res.string.overview_weekdays)
            Column(Modifier.height(108.dp), verticalArrangement = Arrangement.SpaceBetween) {
                for (day in labels) Text(day.toString(), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            }
            Column(Modifier.weight(1f)) {
                Row(Modifier.fillMaxWidth().height(108.dp).semantics { contentDescription = description },
                    horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    repeat(weeks) { week ->
                        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            repeat(7) { offset ->
                                val index = week * 7 + offset
                                val count = counts[index]
                                val color = when {
                                    days[index] > data.anchor -> colors.surfaceContainerLowest
                                    count == 0 -> colors.surfaceContainerLow
                                    else -> colors.primary.copy(alpha = .18f + .82f * count / peak)
                                }
                                Box(Modifier.weight(1f).fillMaxWidth().background(color, RoundedCornerShape(2.dp)))
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    for (point in data.months) Text(stringResource(Res.string.overview_short_month, checkNotNull(point.period.month)),
                        style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                }
            }
        }
    }
}
