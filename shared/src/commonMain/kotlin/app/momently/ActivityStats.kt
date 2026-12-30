package app.momently

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.datetime.*
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock

private val StatsMaxWidth = 1152.dp

internal fun currentStatsMonth() = Clock.System.todayIn(TimeZone.currentSystemDefault()).periodFor(StatsSpan.Month)

private data class Drill(val kind: MediaKind?, val filter: ActivityFilter)

@Composable
internal fun ActivityStats(
    library: MediaLibrary, period: ActivityPeriod, onPeriodChange: (ActivityPeriod) -> Unit,
    registerBack: ((() -> Unit)?) -> Unit = {}, open: (MediaHit) -> Unit,
) {
    var drill by remember(library) { mutableStateOf<Drill?>(null) }
    val scroll = rememberScrollState()
    val target = drill
    if (target != null) {
        val leave = { drill = null }
        DisposableEffect(library) {
            registerBack(leave)
            onDispose { registerBack(null) }
        }
        var kind by remember { mutableStateOf(target.kind) }
        var range by remember { mutableStateOf(period) }
        ActivityTimeline(library, range, { range = it }, leave, kind, { kind = it },
            initialFilter = target.filter.takeIf { it.work?.kind == kind } ?: ActivityFilter(), open = open)
        return
    }
    val selected by rememberUpdatedState(period)
    val feed = remember(library) {
        combine(library.eventDays(), library.enrichment.screenRuntimes, snapshotFlow { selected }) { events, times, range ->
            val today = Clock.System.todayIn(TimeZone.currentSystemDefault())
            listOf(range to dashboardData(events.single(), times, range, today))
        }.flowOn(Dispatchers.Default)
    }
    RecordFeed(feed) { data ->
        val (range, dashboard) = data.single()
        val compact = LocalShellCompact.current
        BoxWithConstraints(Modifier.fillMaxSize().testTag("statsDashboard")) {
            val wide = !compact && maxWidth >= 760.dp && layoutFontScale <= 1.25f
            val stackFavorites = maxWidth < 360.dp
            val inlinePeriod = !compact && maxWidth >= 520.dp * layoutFontScale
            val gutter = if (compact) 16.dp else 24.dp
            Column(Modifier.fillMaxSize()) {
                StatsHeader(range, dashboard, onPeriodChange, inlinePeriod)
                HorizontalDivider()
                Column(Modifier.weight(1f).widthIn(max = StatsMaxWidth).fillMaxWidth()
                    .verticalScroll(scroll).testTag("overviewScroll")
                    .padding(horizontal = gutter, vertical = if (compact) 16.dp else 24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    StatsHero(range, dashboard, wide) { drill = Drill(null, ActivityFilter()) }
                    StatsCategories(dashboard, wide) { drill = Drill(it, ActivityFilter()) }
                    if (dashboard.count == 0) {
                        Text(stringResource(Res.string.stats_none), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (range != ActivityPeriod()) StitchTextButton({ onPeriodChange(ActivityPeriod()) }) {
                            Text(stringResource(Res.string.overview_all_records))
                        }
                    }
                    if (range.undated) {
                        StatsDistribution(dashboard, Modifier.fillMaxWidth()) { drill = Drill(it, ActivityFilter()) }
                        StatsFavorites(range, dashboard, Modifier.fillMaxWidth(), open, stacked = stackFavorites)
                    } else if (wide) {
                        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            StatsDistribution(dashboard, Modifier.weight(1f).fillMaxHeight()) { drill = Drill(it, ActivityFilter()) }
                            StatsTrend(dashboard, Modifier.weight(1f).fillMaxHeight(), onPeriodChange)
                        }
                        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            StatsCalendar(dashboard, Modifier.weight(1f).fillMaxHeight())
                            StatsFavorites(range, dashboard, Modifier.weight(1f).fillMaxHeight(), open)
                        }
                    } else {
                        StatsDistribution(dashboard, Modifier.fillMaxWidth()) { drill = Drill(it, ActivityFilter()) }
                        StatsTrend(dashboard, Modifier.fillMaxWidth(), onPeriodChange)
                        StatsFavorites(range, dashboard, Modifier.fillMaxWidth(), open, stacked = stackFavorites)
                    }
                    StatsRecent(dashboard, wide) { work ->
                        drill = Drill(work?.kind, ActivityFilter(work))
                    }
                    val notes = listOfNotNull(
                        if (dashboard.total > dashboard.summary.minutes) stringResource(Res.string.overview_estimate) else null,
                        if (dashboard.unknownCount > 0) stringResource(Res.string.overview_omitted, dashboard.unknownCount) else null,
                    )
                    if (notes.isNotEmpty()) Text(notes.joinToString(" "), style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (dashboard.hasUndated && !range.undated) {
                        StitchTextButton({ onPeriodChange(ActivityPeriod(undated = true)) }, Modifier.testTag("overviewUndated")) {
                            Text(stringResource(Res.string.stats_missing, dashboard.summary.undated))
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ActivityPeriod.overviewLabel(): String = when {
    undated -> stringResource(Res.string.unknown_date)
    week != null -> week.label
    month != null -> stringResource(Res.string.overview_month_name, checkNotNull(year), month.toString().padStart(2, '0'))
    year != null -> stringResource(Res.string.overview_year_name, year)
    else -> stringResource(Res.string.overview_all)
}

@Composable
private fun StatsHeader(
    period: ActivityPeriod, data: DashboardData, select: (ActivityPeriod) -> Unit, wide: Boolean,
) {
    var calendar by remember { mutableStateOf(false) }
    val compact = LocalShellCompact.current
    val colors = MaterialTheme.colorScheme
    val today = Clock.System.todayIn(TimeZone.currentSystemDefault())
    val switcher = @Composable { modifier: Modifier ->
        Row(modifier.clip(MaterialTheme.shapes.large).background(colors.surfaceContainerLow)
            .padding(4.dp).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(if (wide) 2.dp else 4.dp)) {
            for (span in StatsSpan.entries) {
                val active = !period.undated && span == period.span
                val label = stringResource(when (span) {
                    StatsSpan.Week -> Res.string.overview_week
                    StatsSpan.Month -> Res.string.overview_month
                    StatsSpan.Year -> Res.string.overview_year
                    StatsSpan.All -> Res.string.overview_all
                })
                val cell = if (wide) Modifier else Modifier.weight(1f)
                Box(cell.heightIn(min = if (wide) 24.dp else 32.dp)
                    .testTag("overview" + span.name).clip(MaterialTheme.shapes.small)
                    .background(if (active) colors.surfaceContainerLowest else colors.surfaceContainerLow)
                    .selectable(active, role = Role.Tab) { select(period.anchor(today).periodFor(span)) }
                    .padding(horizontal = if (wide) 12.dp else 2.dp, vertical = if (wide) 3.dp else 4.dp),
                    contentAlignment = Alignment.Center) {
                    Text(label, style = MaterialTheme.typography.labelMedium, color = if (active) colors.onSurface else colors.onSurfaceVariant)
                }
            }
        }
    }
    Column(Modifier.widthIn(max = StatsMaxWidth).fillMaxWidth().testTag("overviewHeader")
        .padding(horizontal = if (compact) 16.dp else 24.dp)
        .padding(top = if (compact) 4.dp else 16.dp, bottom = if (compact) 12.dp else 16.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 0.dp else 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(Res.string.overview_dashboard),
                (if (wide) Modifier else Modifier.weight(1f)).testTag("overviewTitle").semantics { heading() },
                style = if (compact) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold)
            if (wide) {
                Spacer(Modifier.width(12.dp))
                switcher(Modifier)
                Spacer(Modifier.weight(1f))
            }
            val shape = MaterialTheme.shapes.large
            Row(Modifier.testTag("overviewDate").clip(shape).clickable(role = Role.Button) { calendar = true }
                .padding(vertical = if (compact) 8.dp else 0.dp).border(1.dp, colors.outlineVariant, shape)
                .heightIn(min = 32.dp).padding(horizontal = if (compact) 10.dp else 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 4.dp)) {
                StitchIcon(Glyph.Calendar, Modifier.size(16.dp), colors.onSurfaceVariant)
                Text(period.overviewLabel(), style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace)
                if (compact) StitchIcon(Glyph.ChevronDown, Modifier.size(16.dp), colors.onSurfaceVariant)
            }
        }
        if (!wide) switcher(Modifier.fillMaxWidth())
    }
    if (calendar) {
        val choices = remember(period, data.dates, today) {
            val unit = if (period.span == StatsSpan.All) StatsSpan.Month else period.span
            val step = when (unit) {
                StatsSpan.Week -> DateTimeUnit.WEEK
                StatsSpan.Year -> DateTimeUnit.YEAR
                else -> DateTimeUnit.MONTH
            }
            val dates = data.dates + (0..11).map { today.minus(it, step) } + period.anchor(today)
            dates.sortedDescending().map { it.periodFor(unit) }.distinct() +
                if (data.hasUndated) listOf(ActivityPeriod(undated = true)) else emptyList()
        }
        StitchAlertDialog(scrollBody = false, onDismissRequest = { calendar = false },
            title = { Text(stringResource(Res.string.overview_period)) },
            text = {
                LazyColumn(Modifier.heightIn(max = 420.dp).selectableGroup().testTag("overviewDates")) {
                    items(choices) { option ->
                        val current = period == option
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(current, role = Role.RadioButton) { calendar = false; select(option) },
                            verticalAlignment = Alignment.CenterVertically) {
                            StitchRadioButton(current, null)
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(option.overviewLabel())
                                option.week?.let { Text(it.monday.toString() + " – " + it.monday.plus(6, DateTimeUnit.DAY),
                                    style = MaterialTheme.typography.bodySmall) }
                            }
                        }
                    }
                }
            },
            confirmButton = { StitchTextButton({ calendar = false }) { Text(stringResource(Res.string.cancel_label)) } },
        )
    }
}
