package app.momently

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.momently.resources.*
import kotlinx.datetime.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun ArchiveTrendChart(today: LocalDate, stats: ArchiveSessionStats, width: Dp, modifier: Modifier) {
    var span by rememberSaveable { mutableStateOf(ArchiveTrend.Month.name) }
    val trend = ArchiveTrend.valueOf(span)
    val bars = remember(today, stats, trend) { stats.buckets(today, trend) }
    var selected by remember(bars) { mutableIntStateOf(bars.lastIndex) }
    val colors = MaterialTheme.colorScheme
    BoardCard(modifier.testTag("gameAnalysisTrend"), shape = PanelShape) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            BoardHeading(stringResource(Res.string.analysis_trend))
            Row(Modifier.background(colors.surfaceContainerLow, MaterialTheme.shapes.small).padding(3.dp).selectableGroup()) {
                for (choice in ArchiveTrend.entries) {
                    val active = choice == trend
                    val label = when (choice) {
                        ArchiveTrend.Week -> Res.string.overview_week
                        ArchiveTrend.Month -> Res.string.overview_month
                        ArchiveTrend.All -> Res.string.overview_all
                    }
                    Box(Modifier.testTag("gameAnalysis" + choice.name).clip(MaterialTheme.shapes.extraSmall)
                        .background(if (active) colors.surfaceContainerLowest else colors.surfaceContainerLow)
                        .selectable(active, role = Role.Tab) { span = choice.name }
                        .sizeIn(minWidth = if (LocalShellCompact.current) 48.dp else 36.dp,
                            minHeight = if (LocalShellCompact.current) 48.dp else 24.dp)
                        .padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
                        Text(stringResource(label), style = MaterialTheme.typography.labelSmall,
                            color = if (active) colors.onSurface else colors.onSurfaceVariant)
                    }
                }
            }
        }
        val peak = bars.maxOf { it.minutes }
        val point = bars[selected]
        val range = if (peak == 0L) stringResource(Res.string.analysis_no_records)
            else point.start.toString() + " – " + point.end + " · " + mediaDuration(point.minutes, DurationStyle.Exact)
        Text(range, Modifier.testTag("gameAnalysisRange").semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        val yearScale = trend == ArchiveTrend.All && bars.first().start.monthsUntil(today) >= 12
        val height = 112.dp * layoutFontScale.coerceAtLeast(1f)
        val cell = (if (LocalShellCompact.current) 48.dp else 46.dp) * layoutFontScale.coerceAtLeast(1f)
        val scroller = key(span) { rememberScrollState(Int.MAX_VALUE) }
        Row(Modifier.fillMaxWidth().stitchHorizontalScroll(scroller).width(maxOf(width - 32.dp, cell * (bars.size + 1)))
            .selectableGroup(), horizontalArrangement = Arrangement.SpaceBetween) {
            if (peak > 0) {
                Column(Modifier.testTag("gameAnalysisAxis").padding(top = 28.dp * layoutFontScale + 4.dp)
                    .height(height), verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = Alignment.End) {
                    val ticks = if (peak > 1) listOf(peak, peak / 2, 0L) else listOf(peak, 0L)
                    ticks.forEach { minutes ->
                        Text(mediaDuration(minutes, DurationStyle.Compact), style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant)
                    }
                }
            }
            bars.forEachIndexed { index, bucket ->
                val current = index == bars.lastIndex
                val active = index == selected
                val start = bucket.start
                val tick = when {
                    trend == ArchiveTrend.Week -> start.toString().takeLast(5)
                    yearScale -> start.year.toString()
                    else -> stringResource(Res.string.overview_short_month, start.month.ordinal + 1)
                }
                val detail = start.toString() + " – " + bucket.end + " · " + mediaDuration(bucket.minutes, DurationStyle.Exact)
                Column(Modifier.weight(1f).testTag("gameAnalysisBucket-$index")
                    .semantics { contentDescription = detail }
                    .selectable(active, role = Role.Tab) { selected = index },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.height(28.dp * layoutFontScale), contentAlignment = Alignment.Center) {
                        if (active && peak > 0) Text(mediaDuration(bucket.minutes, DurationStyle.Compact),
                            Modifier.background(colors.surfaceContainer, MaterialTheme.shapes.small).padding(horizontal = 8.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall)
                    }
                    Box(Modifier.height(height).fillMaxWidth().padding(horizontal = 5.dp), contentAlignment = Alignment.BottomCenter) {
                        if (bucket.minutes > 0L) Box(Modifier.widthIn(max = 36.dp).fillMaxWidth()
                            .height((height * (bucket.minutes.toFloat() / peak)).coerceAtLeast(2.dp))
                            .background(when {
                                current -> colors.onSurface
                                active -> colors.outline
                                else -> colors.surfaceContainerHighest
                            }, RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp)))
                    }
                    HorizontalDivider()
                    Text(tick, style = MaterialTheme.typography.labelSmall, color = if (current || active) colors.onSurface else colors.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
internal fun ArchiveCalendar(today: LocalDate, stats: ArchiveSessionStats, width: Dp) {
    val start = LocalDate(today.year, today.month, 1).minus(5, DateTimeUnit.MONTH)
    val monday = start.isoWeek().monday
    val weeks = monday.daysUntil(today) / 7 + 1
    val visible = remember(stats, today) { stats.days.filterKeys { it in start..today } }
    val latest = visible.keys.maxOrNull()
    var selected by remember(today, latest) { mutableStateOf<LocalDate?>(null) }
    var hovered by remember(today, latest) { mutableStateOf<LocalDate?>(null) }
    val show = hovered ?: selected ?: latest
    val peak = visible.values.maxOrNull() ?: 0L
    val colors = MaterialTheme.colorScheme
    val shades = listOf(colors.surfaceContainerLow, colors.surfaceContainerHighest, colors.outline, colors.onSurface)
    val compact = LocalShellCompact.current
    val cellWidth = ((width - 64.dp) / weeks).coerceAtLeast(if (compact) 48.dp else 16.dp)
    val cellHeight = if (compact) 48.dp else 18.dp
    val square = RoundedCornerShape(2.dp)
    BoardCard(Modifier.fillMaxWidth().testTag("gameAnalysisCalendar"), shape = PanelShape) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            BoardHeading(stringResource(Res.string.analysis_calendar))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(Res.string.analysis_less), style = MaterialTheme.typography.labelSmall)
                for (shade in shades) Box(Modifier.size(12.dp).background(shade, square))
                Text(stringResource(Res.string.analysis_more), style = MaterialTheme.typography.labelSmall)
            }
        }
        val activity = stringResource(Res.string.analysis_activity, visible.size)
        val day = show?.let { it.toString() + " · " + mediaDuration(visible[it] ?: 0L, DurationStyle.Exact) }
        val caption = when {
            day == null -> activity
            selected == null && hovered == null -> activity + " · " + stringResource(Res.string.analysis_latest, day)
            else -> activity + " · " + day
        }
        Text(caption, Modifier.testTag("gameAnalysisDate").semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val labels = stringResource(Res.string.overview_weekdays)
            Column(Modifier.height(cellHeight * 7), verticalArrangement = Arrangement.SpaceBetween) {
                for (label in labels) Box(Modifier.height(cellHeight), contentAlignment = Alignment.Center) {
                    Text(label.toString(), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                }
            }
            Row(Modifier.weight(1f).stitchHorizontalScroll(rememberScrollState(Int.MAX_VALUE))
                .pointerInput(start, today, compact, cellWidth, cellHeight) {
                    if (compact) return@pointerInput
                    // Row may have unused width after its last cell. Hit-test the measured cell
                    // pitch, including per-cell pixel rounding, rather than scaling the row.
                    val pitchX = cellWidth.roundToPx()
                    val pitchY = cellHeight.roundToPx()
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.type == PointerEventType.Exit) hovered = null
                            if (event.type == PointerEventType.Move || event.type == PointerEventType.Enter) {
                                val pos = event.changes.firstOrNull()?.position ?: continue
                                val column = (pos.x / pitchX).toInt()
                                val row = (pos.y / pitchY).toInt()
                                hovered = monday.plus(column * 7 + row, DateTimeUnit.DAY).takeIf { it in start..today }
                            }
                        }
                    }
                }) {
                repeat(weeks) { column ->
                    Column {
                        repeat(7) { row ->
                            val date = monday.plus(column * 7 + row, DateTimeUnit.DAY)
                            val cell = Modifier.size(cellWidth, cellHeight)
                            if (date !in start..today) {
                                Spacer(cell)
                            } else {
                                val minutes = visible[date] ?: 0L
                                val level = when {
                                    minutes == 0L -> 0
                                    minutes * 3 <= peak -> 1
                                    minutes * 3 <= peak * 2 -> 2
                                    else -> 3
                                }
                                val hint = date.toString() + " · " + mediaDuration(minutes, DurationStyle.Exact)
                                val mark = if ((hovered ?: selected) == date) Modifier.border(1.dp, colors.onSurface, square) else Modifier
                                Box(cell.testTag("gameAnalysisDay-$date").semantics { contentDescription = hint }
                                    .clickable(role = Role.Button) { hovered = null; selected = date }
                                    .then(mark).padding(2.dp).background(shades[level], square))
                            }
                        }
                    }
                }
            }
        }
    }
}
