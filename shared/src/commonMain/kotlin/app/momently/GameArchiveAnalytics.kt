package app.momently

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.momently.resources.*
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

@Composable
internal fun GameArchiveAnalytics(archive: GameArchive) {
    val stats = remember(archive) { archive.sessionStats() }
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("gameAnalysis")) {
        val wide = maxWidth >= 744.dp * layoutFontScale
        val single = maxWidth < 260.dp * layoutFontScale
        val chartWidth = if (wide) (maxWidth - 16.dp) / 2.35f else maxWidth
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (wide) 24.dp else 16.dp)) {
            AnalysisSummary(archive, stats, wide, single)
            if (stats.days.isEmpty()) {
                PlatformChart(archive, chartWidth < 340.dp * layoutFontScale, Modifier.fillMaxWidth())
                Text(stringResource(Res.string.analysis_no_records), Modifier.testTag("gameAnalysisEmpty"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                return@Column
            }
            if (wide) {
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    ArchiveTrendChart(archive.today, stats, chartWidth * 1.35f, Modifier.weight(1.35f).fillMaxHeight())
                    PlatformChart(archive, chartWidth < 340.dp * layoutFontScale, Modifier.weight(1f).fillMaxHeight())
                }
            } else {
                ArchiveTrendChart(archive.today, stats, chartWidth, Modifier.fillMaxWidth())
                PlatformChart(archive, chartWidth < 340.dp * layoutFontScale, Modifier.fillMaxWidth())
            }
            ArchiveCalendar(archive.today, stats, this@BoxWithConstraints.maxWidth)
        }
    }
}

@Composable
private fun AnalysisSummary(archive: GameArchive, stats: ArchiveSessionStats, wide: Boolean, single: Boolean) {
    val colors = MaterialTheme.colorScheme
    val metrics = listOfNotNull(
        Triple(Res.string.analysis_time, if (archive.totalMinutes > 0) mediaDuration(archive.totalMinutes)
            else stringResource(Res.string.analysis_unplayed), "Time"),
        if (archive.sessions.isNotEmpty()) Triple(Res.string.analysis_sessions,
            stringResource(Res.string.analysis_sessions_count, archive.sessions.size), "Sessions") else null,
        if (stats.days.isNotEmpty()) Triple(Res.string.analysis_days,
            stringResource(Res.string.analysis_days_count, stats.days.size), "Days") else null,
        if (stats.days.isNotEmpty()) Triple(Res.string.analysis_average,
            stats.averageMinutes?.let { mediaDuration(it) } ?: "—", "Average") else null,
    )
    FlowRow(Modifier.fillMaxWidth().testTag("gameAnalysisSummary"),
        maxItemsInEachRow = if (wide) 4 else if (single) 1 else 2,
        horizontalArrangement = Arrangement.spacedBy(if (wide) 12.dp else 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((label, value, tag) in metrics) {
            Column(Modifier.weight(1f).testTag("gameAnalysis$tag").semantics(mergeDescendants = true) {}
                .background(colors.surfaceContainerLow, PanelShape)
                .border(1.dp, colors.outlineVariant, PanelShape).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(label), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                Text(value, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
            }
        }
    }
    if (stats.days.isEmpty() && archive.games.any { it.details.priorMinutes > 0 || it.storeMinutes != null || it.consoleMinutes != null }) {
        Text(stringResource(Res.string.archive_undated), style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant)
    }
    if (!stats.complete && stats.days.isNotEmpty()) Text(stringResource(if (archive.games.any { it.consoleDays.isNotEmpty() }) Res.string.client_analysis else Res.string.analysis_partial), Modifier.testTag("gameAnalysisPartial"),
        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
}

@Composable
private fun PlatformChart(archive: GameArchive, stacked: Boolean, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val platforms = archive.platforms
    val total = archive.totalMinutes
    val shades = listOf(colors.onSurface, colors.outline, colors.onSurfaceVariant, colors.secondary, colors.tertiary)
    val swatches = platforms.mapIndexed { index, item ->
        if (item.minutes > 0) shades[index % shades.size] else colors.surfaceContainerHighest
    }
    val ratios = platforms.map { if (it.minutes > 0 && total > 0) it.minutes.toDouble() / total else 0.0 }
    BoardCard(modifier.testTag("gameAnalysisPlatforms"), shape = PanelShape) {
        BoardHeading(stringResource(Res.string.analysis_platforms))
        Spacer(Modifier.weight(1f))
        FlowRow(Modifier.fillMaxWidth(), maxItemsInEachRow = if (stacked) 1 else 2,
            itemVerticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(if (stacked) Modifier.fillMaxWidth() else Modifier, contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(116.dp).padding(10.dp)) {
                    val stroke = Stroke(size.minDimension * .15f)
                    drawCircle(colors.surfaceContainerLow, style = stroke)
                    var start = -90f
                    ratios.forEachIndexed { index, ratio ->
                        val sweep = (ratio * 360).toFloat()
                        if (sweep > 0) drawArc(swatches[index], start, sweep, useCenter = false, style = stroke)
                        start += sweep
                    }
                }
                val text = mediaDuration(total.takeIf { it > 0 }, DurationStyle.Compact)
                if (text.length <= 9 && layoutFontScale <= 1.25f) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(Res.string.overview_total), style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (platforms.isEmpty()) Text(stringResource(Res.string.analysis_unplayed), style = MaterialTheme.typography.bodySmall)
                platforms.forEachIndexed { index, item ->
                    val ratio = ratios[index]
                    val label = if (ratio > 0.0) {
                        val percent = if (ratio < .005) "<1%" else "${(ratio * 100).roundToInt()}%"
                        percent + " · " + mediaDuration(item.minutes, DurationStyle.Compact)
                    } else "— · " + stringResource(Res.string.analysis_unplayed)
                    Row(Modifier.fillMaxWidth().testTag("gameAnalysisPlatform-$index").semantics(mergeDescendants = true) {},
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.size(10.dp).background(swatches[index], CircleShape))
                        FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceBetween,
                            itemVerticalAlignment = Alignment.CenterVertically) {
                            Text(item.name.ifBlank { stringResource(Res.string.stats_unknown_platform) },
                                Modifier.padding(end = 6.dp), style = MaterialTheme.typography.bodySmall)
                            Text(label, style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace,
                                color = if (ratio > 0) colors.onSurface else colors.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.weight(1f))
    }
}
