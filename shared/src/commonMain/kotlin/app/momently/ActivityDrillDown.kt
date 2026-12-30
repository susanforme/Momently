package app.momently

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.momently.media.*
import app.momently.resources.*
import kotlinx.datetime.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun ActivityDrillDown(
    summary: ActivitySummary, period: ActivityPeriod, select: (ActivityPeriod) -> Unit,
    filter: ActivityFilter, onFilter: (ActivityFilter) -> Unit, expanded: Boolean,
) {
    var pick by remember { mutableStateOf(false) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (period.year != null) {
            val weeks = summary.weeks
            val label = stringResource(Res.string.stats_weeks)
            val choices = listOf(SelectOption(label, "statsWeek-all", period.week == null)) + weeks.map {
                SelectOption(it.label, "statsWeek-" + it.label, it == period.week)
            }
            StitchSelect(period.week?.label ?: label, "statsWeek", choices) {
                select(ActivityPeriod(period.year, week = weeks.getOrNull(it - 1)))
            }
        }
        if (expanded && summary.works.isNotEmpty()) StitchTextButton({ pick = true }, Modifier.testTag("statsWorks")) {
            Text(stringResource(Res.string.stats_choose_work))
        }
        if (filter != ActivityFilter()) StitchTextButton({ onFilter(ActivityFilter()) }, Modifier.testTag("statsResetWork")) {
            Text(stringResource(Res.string.clear_filters))
        }
    }
    val week = period.week
    if (week != null) Text(week.monday.toString() + " – " + week.monday.plus(6, DateTimeUnit.DAY),
        Modifier.testTag("statsWeekRange"), style = MaterialTheme.typography.bodySmall)
    summary.works.firstOrNull { it.first == filter.work }?.let { Text(it.second.title, style = MaterialTheme.typography.labelLarge) }
    if (expanded) {
        with(summary.totals) {
            if (screenings > 0) StatLine(stringResource(Res.string.stats_films, films, screenings), "statsFilms")
            if (episodes > 0) StatLine(stringResource(Res.string.stats_episodes, episodes, rewatches), "statsEpisodes")
            if (albumPlays > 0 || songPlays > 0) {
                StatLine(stringResource(Res.string.stats_albums, albums, albumPlays), "statsAlbums")
                StatLine(stringResource(Res.string.stats_songs, songs, songPlays), "statsSongs")
            }
        }
    }
    if (expanded || filter.platform != null) for (item in summary.platforms) {
        val label = item.platform.ifBlank { stringResource(Res.string.stats_unknown_platform) }
        val lines = listOfNotNull(
            stringResource(Res.string.stats_platform_time, label, mediaDuration(item.minutes)),
            item.prior.takeIf { it > 0 }?.let { stringResource(Res.string.stats_prior, mediaDuration(it)) },
            item.lifetime?.let { stringResource(Res.string.stats_lifetime, mediaDuration(it)) },
        )
        StitchTextButton({ onFilter(filter.copy(platform = item.platform.takeUnless { filter.platform == it })) },
            Modifier.testTag("statsPlatform-" + item.platform)) {
            Text(lines.joinToString(" · "), style = MaterialTheme.typography.labelLarge)
        }
    }
    if (pick) StitchAlertDialog(
        scrollBody = false,
        onDismissRequest = { pick = false },
        title = { Text(stringResource(Res.string.stats_choose_work)) },
        text = {
            val queryState = rememberTextFieldState()
            val query = queryState.text.toString()
            val matches = remember(summary.works, query) {
                summary.works.filter { (_, hit) -> hit.title.contains(query.trim(), true) || hit.subtitle.contains(query.trim(), true) }
            }
            Column {
                StitchSearch(queryState, stringResource(Res.string.stats_find_work),
                    Modifier.fillMaxWidth().testTag("statsWorkQuery"))
                if (matches.isEmpty()) Text(stringResource(Res.string.stats_none))
                LazyColumn(Modifier.heightIn(max = 400.dp)) {
                    items(matches, key = { it.first.kind.name + it.first.id }) { (ref, hit) ->
                        Column(Modifier.fillMaxWidth().testTag("statsWork-" + ref.kind.name + "-" + ref.id)
                            .clickable(role = Role.Button) { onFilter(filter.copy(work = ref)); pick = false }
                            .padding(vertical = 10.dp)) {
                            Text(hit.title, style = MaterialTheme.typography.titleMedium)
                            Text(listOf(hit.kind.label(), hit.subtitle).filter(String::isNotBlank).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = { StitchTextButton({ pick = false }) { Text(stringResource(Res.string.cancel_label)) } },
    )
}

@Composable
private fun StatLine(value: String, tag: String) {
    Text(value, Modifier.padding(top = 6.dp).testTag(tag), style = MaterialTheme.typography.bodyMedium)
}
