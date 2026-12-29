package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.momently.media.EpisodeMark
import app.momently.media.SeriesEntry
import app.momently.media.SeriesLibrary
import app.momently.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun SeriesBatchDialog(
    entry: SeriesEntry,
    initialSeason: Int,
    library: SeriesLibrary,
    dismiss: () -> Unit,
    saved: (Int) -> Unit,
) {
    var season by rememberSaveable { mutableStateOf(initialSeason.toString()) }
    var through by rememberSaveable { mutableStateOf("") }
    var mark by rememberSaveable { mutableStateOf(true) }
    val number = season.toIntOrNull()?.takeIf { it >= 0 }
    val end = through.toIntOrNull()?.takeIf { it in 1..1000 }
    val valid = number != null && (!mark || through.isEmpty() || end != null)
    val known = remember(entry, number) {
        entry.seasons.firstOrNull { it.number == number }?.episodes.orEmpty().associateBy { it.number }
    }
    val candidates = remember(known, mark, end) {
        if (mark && end != null) (1..end).toList() else known.keys.sorted()
    }
    val eligible = remember(known, mark, candidates) {
        candidates.filterTo(linkedSetOf()) { index ->
            val current = known[index]
            if (mark) current?.watched != true else current?.seenWithoutHistory == true && current.watches.isEmpty()
        }
    }
    // Rebuilding a preview never grants permission for episodes the user did not select.
    var selected by remember(entry.id, number, mark, through, known) { mutableStateOf(emptySet<Int>()) }
    val targets = selected.intersect(eligible).sorted().map { EpisodeMark(it, known[it]?.id) }
    EntryDialog(
        title = stringResource(Res.string.series_batch),
        dirty = false,
        valid = valid && targets.isNotEmpty(),
        onDismiss = dismiss,
        onSave = {
            val seasonNumber = checkNotNull(number)
            library.setEpisodeMarks(entry.id, seasonNumber, targets, mark)
            saved(seasonNumber)
        },
    ) {
        Text(entry.details.title, style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(mark, { mark = true }, label = { Text(stringResource(Res.string.series_mark_many)) },
                modifier = Modifier.testTag("seriesMark"))
            FilterChip(!mark, { mark = false }, label = { Text(stringResource(Res.string.series_unmark_many)) },
                modifier = Modifier.testTag("seriesUnmark"))
        }
        OutlinedTextField(season, { season = it; through = "" }, Modifier.fillMaxWidth().testTag("seriesBatchSeason"),
            singleLine = true, isError = number == null, label = { Text(stringResource(Res.string.series_season)) },
            supportingText = { Text(stringResource(Res.string.series_special)) })
        if (mark) OutlinedTextField(through, { through = it }, Modifier.fillMaxWidth().testTag("seriesThrough"),
            singleLine = true, isError = through.isNotEmpty() && end == null,
            label = { Text(stringResource(Res.string.series_until)) },
            supportingText = { Text(stringResource(Res.string.series_limit)) })
        Text(stringResource(Res.string.series_mark_help), style = MaterialTheme.typography.bodySmall)
        if (valid) {
            Text(stringResource(Res.string.series_mark_count, selected.size, targets.count { it.expectedId == null },
                candidates.count { known[it]?.watches?.isNotEmpty() == true }), style = MaterialTheme.typography.labelLarge)
            if (eligible.isEmpty()) Text(stringResource(Res.string.series_mark_empty))
            else TextButton({
                selected = if (selected == eligible) emptySet() else eligible
            }, Modifier.testTag("seriesBatchAll")) {
                Text(stringResource(if (selected == eligible) Res.string.series_reset else Res.string.series_entire))
            }
            if (candidates.isNotEmpty()) LazyColumn(Modifier.fillMaxWidth().heightIn(max = 224.dp)
                .testTag("seriesBatchEpisodes")) {
                items(candidates, key = { it }) { index ->
                    val item = known[index]
                    val checked = index in selected
                    val enabled = index in eligible
                    Row(Modifier.fillMaxWidth().testTag("seriesBatch-$index")
                        .toggleable(checked, enabled = enabled, role = Role.Checkbox) { select ->
                            selected = if (select) selected + index else selected - index
                        }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Checkbox(checked, null, enabled = enabled)
                        Column(Modifier.weight(1f)) {
                            Text(if (number == 0) stringResource(Res.string.series_special_label, index)
                                else stringResource(Res.string.series_label, checkNotNull(number), index))
                            if (item != null && item.title.isNotBlank()) {
                                Text(item.title, style = MaterialTheme.typography.titleSmall)
                            }
                            val context = when {
                                item == null -> Res.string.series_new_number
                                item.watches.isNotEmpty() -> Res.string.series_protected
                                item.watched -> Res.string.seen_no_history
                                else -> Res.string.series_unplayed
                            }
                            Text(stringResource(context), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (item != null && item.progressMinutes > 0) {
                                Text(stringResource(Res.string.series_resume, item.progressMinutes),
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
}
