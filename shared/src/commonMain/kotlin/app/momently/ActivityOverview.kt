package app.momently

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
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

internal data class ActivityPeriod(val year: Int? = null, val month: Int? = null, val undated: Boolean = false) {
    fun includes(day: LocalDate?): Boolean = when {
        undated -> day == null
        year == null -> true
        else -> day != null && day.year == year && (month == null || day.month.ordinal + 1 == month)
    }
}

internal typealias ActivityDay = Map.Entry<LocalDate?, List<ActivityEntry>>

internal data class ActivitySummary(
    val days: List<ActivityDay>,
    val years: List<Int>,
    val counts: Map<MediaKind, Int>,
    val undated: Int,
    val minutes: Long,
    val top: List<Pair<MediaHit, Int>>,
    val chartYear: Int?,
    val months: List<Int>,
)

internal fun activitySummary(groups: List<ActivityDay>, period: ActivityPeriod): ActivitySummary {
    val days = groups.filter { period.includes(it.key) }
    val years = groups.mapNotNull { it.key?.year }.distinct().sortedDescending()
    val chartYear = if (period.undated) null else period.year ?: years.firstOrNull()
    val months = MutableList(12) { 0 }
    for ((date, entries) in groups) {
        if (date != null && date.year == chartYear) months[date.month.ordinal] += entries.size
    }
    var minutes = 0L
    val counts = mutableMapOf<MediaKind, Int>()
    val frequency = mutableMapOf<MediaRef, Int>()
    val titles = mutableMapOf<MediaRef, MediaHit>()
    for (day in days) for (row in day.value) {
        val key = row.ref
        counts[key.kind] = counts.getOrElse(key.kind) { 0 } + 1
        frequency[key] = frequency.getOrElse(key) { 0 } + 1
        titles[key] = row.hit
        if (key.kind == MediaKind.GAME) minutes += row.minutes ?: 0
    }
    val top = frequency.entries.sortedWith(
        compareByDescending<Map.Entry<MediaRef, Int>> { it.value }.thenBy { titles.getValue(it.key).title }
            .thenBy { it.key.kind }.thenBy { it.key.id },
    ).take(3).map { titles.getValue(it.key) to it.value }
    return ActivitySummary(days, years, counts, groups.firstOrNull { it.key == null }?.value?.size ?: 0,
        minutes, top, chartYear, months)
}

@Composable
internal fun ActivityOverview(summary: ActivitySummary, period: ActivityPeriod, select: (ActivityPeriod) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    SettingsPanel(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                var yearOpen by remember { mutableStateOf(false) }
                var monthOpen by remember { mutableStateOf(false) }
                val years = stringResource(Res.string.stats_years)
                val unknown = stringResource(Res.string.unknown_date)
                val months = stringResource(Res.string.stats_months)
                Box {
                    OutlinedButton({ yearOpen = true }, Modifier.testTag("statsYear"), shape = PanelShape,
                        contentPadding = PaddingValues(horizontal = 10.dp)) {
                        StitchIcon(Glyph.Calendar, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (period.undated) unknown else period.year?.toString() ?: years)
                    }
                    DropdownMenu(yearOpen, { yearOpen = false }) {
                        DropdownMenuItem(text = { Text(years) }, modifier = Modifier.testTag("statsYear-all"),
                            onClick = { yearOpen = false; select(ActivityPeriod()) })
                        for (year in summary.years) {
                            DropdownMenuItem(text = { Text(year.toString()) }, modifier = Modifier.testTag("statsYear-$year"),
                                onClick = { yearOpen = false; select(ActivityPeriod(year)) })
                        }
                        if (summary.undated > 0) DropdownMenuItem(text = { Text(unknown) },
                            modifier = Modifier.testTag("statsYear-undated"),
                            onClick = { yearOpen = false; select(ActivityPeriod(undated = true)) })
                    }
                }
                if (period.year != null) Box {
                    OutlinedButton({ monthOpen = true }, Modifier.testTag("statsMonth"), shape = PanelShape,
                        contentPadding = PaddingValues(horizontal = 10.dp)) {
                        Text(period.month?.let { stringResource(Res.string.stats_month, it) } ?: months)
                    }
                    DropdownMenu(monthOpen, { monthOpen = false }) {
                        DropdownMenuItem(text = { Text(months) }, modifier = Modifier.testTag("statsMonth-all"),
                            onClick = { monthOpen = false; select(period.copy(month = null)) })
                        for (month in 1..12) {
                            DropdownMenuItem(text = { Text(stringResource(Res.string.stats_month, month)) },
                                modifier = Modifier.testTag("statsMonth-$month"),
                                onClick = { monthOpen = false; select(period.copy(month = month)) })
                        }
                    }
                }
                TextButton({ expanded = !expanded }, Modifier.testTag("statsExpand"),
                    contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Text(stringResource(Res.string.stats_title))
                    StitchIcon(Glyph.ChevronRight, Modifier.size(16.dp).rotate(if (expanded) 90f else 0f))
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(Res.string.stats_total, summary.counts.values.sum()), Modifier.testTag("statsTotal"),
                    style = MaterialTheme.typography.titleSmall)
                Text(stringResource(Res.string.stats_game_time, summary.minutes.toString()), Modifier.testTag("statsTime"),
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                if (period == ActivityPeriod() && summary.undated > 0) {
                    Text(stringResource(Res.string.stats_missing, summary.undated),
                        style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                }
            }
            if (expanded) {
                HorizontalDivider(Modifier.padding(vertical = 12.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (kind in MediaKind.entries) {
                        Text(kind.label() + " · " + (summary.counts[kind] ?: 0),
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
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text((index + 1).toString(), color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
                            Text(hit.kind.label() + " · " + hit.title, Modifier.weight(1f).testTag("statsTop-$index"),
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
