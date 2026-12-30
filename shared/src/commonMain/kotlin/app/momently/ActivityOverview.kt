package app.momently

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.momently.media.MediaHit
import app.momently.media.MediaKind
import app.momently.media.MediaRef
import app.momently.resources.*
import kotlinx.datetime.LocalDate
import org.jetbrains.compose.resources.stringResource

internal typealias ActivityDay = Map.Entry<LocalDate?, List<ActivityEntry>>

internal data class ActivitySummary(
    val days: List<ActivityDay>,
    val years: List<Int>,
    val counts: Map<MediaKind, Int>,
    val undated: Int,
    val durations: Map<MediaKind, Long>,
    val unknownCount: Int,
    val top: List<Pair<MediaHit, Int>>,
    val chartYear: Int?,
    val months: List<Int>,
    val weeks: List<IsoWeek>,
    val totals: ActivityTotals,
    val works: List<Pair<MediaRef, MediaHit>>,
    val platforms: List<PlatformTime>,
    val topIds: List<MediaRef>,
) {
    val minutes get() = durations[MediaKind.GAME] ?: 0L
    val totalMinutes = durations.values.sum()
}

internal fun activitySummary(
    groups: List<ActivityDay>, period: ActivityPeriod, filter: ActivityFilter = ActivityFilter(),
    baselines: List<PlatformBaseline> = emptyList(),
    runtimes: Map<MediaRef, Int> = emptyMap(),
): ActivitySummary {
    val scoped = if (filter == ActivityFilter()) groups else groups.associate { (date, entries) ->
        date to entries.filter(filter::includes)
    }.filterValues { it.isNotEmpty() }.entries.toList()
    val days = scoped.filter { period.includes(it.key) }
    val years = groups.mapNotNull { it.key?.year }.distinct().sortedDescending()
    val weeks = groups.mapNotNull { it.key }.filter { it.year == period.year || it.isoWeek().year == period.year }
        .map { it.isoWeek() }.distinct().sortedByDescending { it.monday }
    val chartYear = if (period.undated || period.week != null) null else period.year ?: years.firstOrNull()
    val months = MutableList(12) { 0 }
    for ((date, entries) in scoped) {
        if (date != null && date.year == chartYear) months[date.month.ordinal] += entries.size
    }
    val durations = mutableMapOf<MediaKind, Long>()
    var unknownCount = 0
    val counts = mutableMapOf<MediaKind, Int>()
    val frequency = mutableMapOf<MediaRef, Int>()
    val titles = mutableMapOf<MediaRef, MediaHit>()
    val episodes = mutableSetOf<Pair<MediaRef, String>>()
    val albumIds = mutableSetOf<MediaRef>()
    var albums = 0
    val byPlatform = mutableMapOf<String, Long>()
    for (day in days) for (row in day.value) {
        val key = row.work
        if (row.album) { albums++; albumIds.add(key) }
        if (row.hit.kind == MediaKind.SERIES) episodes.add(key to (row.episodeId ?: row.hit.subtitle))
        val duration = row.durationMinutes(runtimes)
        if (duration == null) unknownCount++
        else durations[key.kind] = (durations[key.kind] ?: 0L) + duration
        if (row.hit.kind == MediaKind.GAME) {
            val platform = row.platform.orEmpty()
            byPlatform[platform] = (byPlatform[platform] ?: 0L) + (duration ?: 0L)
        }
        counts[key.kind] = counts.getOrElse(key.kind) { 0 } + 1
        frequency[key] = frequency.getOrElse(key) { 0 } + 1
        titles[key] = row.hit
    }
    val topIds = frequency.entries.sortedWith(
        compareByDescending<Map.Entry<MediaRef, Int>> { it.value }.thenBy { titles.getValue(it.key).title }
            .thenBy { it.key.kind }.thenBy { it.key.id },
    ).take(3).map { it.key }
    val top = topIds.map { titles.getValue(it) to frequency.getValue(it) }
    val totals = ActivityTotals(
        frequency.keys.count { it.kind == MediaKind.MOVIE }, counts[MediaKind.MOVIE] ?: 0,
        episodes.size, (counts[MediaKind.SERIES] ?: 0) - episodes.size,
        albumIds.size, albums, frequency.keys.count { it.kind == MediaKind.MUSIC } - albumIds.size,
        (counts[MediaKind.MUSIC] ?: 0) - albums,
    )
    val history = if (period == ActivityPeriod()) baselines.filter {
        (filter.work == null || it.work == filter.work) && (filter.platform == null || it.platform == filter.platform)
    }.groupBy { it.platform } else emptyMap()
    val platforms = (byPlatform.keys + history.keys).sorted().map { name ->
        val prior = history[name].orEmpty()
        PlatformTime(name, byPlatform[name] ?: 0, prior.sumOf { it.prior },
            prior.mapNotNull { it.lifetime }.takeIf { it.isNotEmpty() }?.sum())
    }
    return ActivitySummary(days, years, counts, scoped.firstOrNull { it.key == null }?.value?.size ?: 0,
        durations, unknownCount, top, chartYear, months, weeks, totals, titles.toList(), platforms, topIds)
}

@Composable
internal fun ActivityOverview(
    summary: ActivitySummary, period: ActivityPeriod, select: (ActivityPeriod) -> Unit,
    filter: ActivityFilter, onFilter: (ActivityFilter) -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    SettingsPanel(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            FlowRow(Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val years = stringResource(Res.string.stats_years)
                val unknown = stringResource(Res.string.unknown_date)
                val months = stringResource(Res.string.stats_months)
                val choices = listOf(ActivityPeriod()) + summary.years.map { ActivityPeriod(it) } +
                    if (summary.undated > 0) listOf(ActivityPeriod(undated = true)) else emptyList()
                StitchSelect(if (period.undated) unknown else period.year?.toString() ?: years, "statsYear",
                    choices.map { item ->
                        val label = if (item.undated) unknown else item.year?.toString() ?: years
                        val key = if (item.undated) "undated" else item.year?.toString() ?: "all"
                        SelectOption(label, "statsYear-$key", item == period.copy(month = null, week = null))
                    }, icon = Glyph.Calendar) { select(choices[it]) }
                if (period.year != null) {
                    val options = (0..12).map { month ->
                        if (month == 0) SelectOption(months, "statsMonth-all", period.month == null)
                        else SelectOption(stringResource(Res.string.stats_month, month), "statsMonth-$month", period.month == month)
                    }
                    StitchSelect(options[period.month ?: 0].label, "statsMonth", options) {
                        select(period.copy(month = it.takeIf { month -> month > 0 }, week = null))
                    }
                }
                StitchTextButton({ expanded = !expanded }, Modifier.testTag("statsExpand"),
                    contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Text(stringResource(Res.string.stats_title))
                    StitchIcon(Glyph.ChevronRight, Modifier.size(16.dp).rotate(if (expanded) 90f else 0f))
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(Res.string.stats_total, summary.counts.values.sum()), Modifier.testTag("statsTotal"),
                    style = MaterialTheme.typography.titleSmall)
                Text(stringResource(Res.string.stats_duration, mediaDuration(summary.totalMinutes.takeIf { it > 0L })),
                    Modifier.testTag("statsTime"),
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                if (period == ActivityPeriod() && summary.undated > 0) {
                    Text(stringResource(Res.string.stats_missing, summary.undated),
                        style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                }
            }
            val notes = listOfNotNull(
                if (summary.totalMinutes > summary.minutes) stringResource(Res.string.overview_estimate) else null,
                if (summary.unknownCount > 0) stringResource(Res.string.overview_omitted, summary.unknownCount) else null,
            )
            if (notes.isNotEmpty()) Text(notes.joinToString(" "), Modifier.padding(top = 4.dp),
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            ActivityDrillDown(summary, period, select, filter, onFilter, expanded)
            if (expanded) {
                HorizontalDivider(Modifier.padding(vertical = 12.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (kind in MediaKind.entries) {
                        val duration = summary.durations[kind]?.let { mediaDuration(it) }
                        Text(listOfNotNull(kind.label(), (summary.counts[kind] ?: 0).toString(), duration).joinToString(" · "),
                            Modifier.testTag("stats-" + kind.name), style = MaterialTheme.typography.labelLarge)
                    }
                }
                if (summary.chartYear != null) {
                    Text(stringResource(Res.string.stats_trend, summary.chartYear),
                        Modifier.padding(top = 12.dp, bottom = 6.dp), style = MaterialTheme.typography.titleSmall)
                    MonthlyActivity(summary.months, period.month)
                }
                if (summary.top.isNotEmpty()) {
                    Text(stringResource(Res.string.stats_top),
                        Modifier.padding(top = 12.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall)
                    summary.top.forEachIndexed { index, (hit, count) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text((index + 1).toString(), color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
                            Text(hit.kind.label() + " · " + hit.title, Modifier.weight(1f).testTag("statsTop-$index")
                                .clickable(role = Role.Button) { onFilter(filter.copy(work = summary.topIds[index])) },
                                maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                            Text(count.toString(), style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
                Text(stringResource(Res.string.stats_scope), Modifier.padding(top = 8.dp),
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun MonthlyActivity(months: List<Int>, selected: Int?) {
    val max = months.max().coerceAtLeast(1)
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().testTag("statsChart"), horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.Bottom) {
        months.forEachIndexed { index, count ->
            val month = index + 1
            val caption = stringResource(Res.string.stats_month_count, month, count)
            val ink = if (month == selected) colors.tertiary else colors.primary
            Column(Modifier.weight(1f).clearAndSetSemantics { contentDescription = caption },
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text(count.toString(), style = MaterialTheme.typography.labelSmall, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, color = ink)
                Box(Modifier.widthIn(max = 32.dp).fillMaxWidth(.72f).height(56.dp), contentAlignment = Alignment.BottomCenter) {
                    Box(Modifier.fillMaxWidth().fillMaxHeight(count.toFloat() / max).clip(MaterialTheme.shapes.extraSmall)
                        .background(ink))
                }
                Text(month.toString(), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            }
        }
    }
}
