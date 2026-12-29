package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import app.momently.media.SeriesDraft
import app.momently.media.SeriesEntry
import app.momently.media.SeriesLibrary
import app.momently.media.Watch
import app.momently.media.WatchDraft
import app.momently.media.isValidEventDate
import app.momently.media.MediaKind
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock

@Composable
internal fun SeriesShelf(library: SeriesLibrary, request: OpenEntry?) {
    var adding by rememberSaveable { mutableStateOf(false) }
    RecordShelf(
        request = request,
        records = library.entries,
        id = { it.id },
        title = { it.details.title },
        subtitle = { stringResource(Res.string.series_count, it.watchedCount) },
        favorite = { it.details.favorite },
        matches = { series, search ->
            series.details.title.contains(search, ignoreCase = true) ||
                series.details.note.contains(search, ignoreCase = true)
        },
        addLabel = stringResource(Res.string.series_add),
        onAdd = { adding = true },
        details = { entry -> key(entry.id) { SeriesDetails(entry, library) } },
    )
    if (adding) SeriesEditor(library, null) { adding = false }
}

@Composable
private fun SeriesDetails(entry: SeriesEntry, library: SeriesLibrary) {
    EntryMetadata(MediaKind.SERIES, entry.id, entry.details.title)
    var editing by rememberSaveable { mutableStateOf(false) }
    var correctingId by rememberSaveable { mutableStateOf<String?>(null) }
    var recording by rememberSaveable { mutableStateOf(false) }
    var season by rememberSaveable { mutableIntStateOf(1) }
    var episode by rememberSaveable { mutableIntStateOf(1) }
    var openSeason by rememberSaveable { mutableStateOf<Int?>(null) }
    val regular = entry.seasons.filter { it.number != 0 }
    val nextSeason = regular.firstOrNull { group -> group.episodes.any { !it.watched || it.progressMinutes > 0 } }
    val group = entry.seasons.firstOrNull { it.number == openSeason } ?: nextSeason ?: regular.lastOrNull() ?: entry.seasons.firstOrNull()
    val details = entry.details
    Text(stringResource(Res.string.series_count, entry.watchedCount))
    details.rating?.let { Text(stringResource(Res.string.my_rating) + "  " + ratingText(it) + " / 10") }
    if (details.favorite) Text(stringResource(Res.string.favorite_label), color = MaterialTheme.colorScheme.primary)
    if (details.note.isNotBlank()) Text(details.note)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
        Button({
            season = group?.number ?: 1
            val next = group?.episodes?.firstOrNull { !it.watched || it.progressMinutes > 0 }
            val last = group?.episodes?.lastOrNull()?.number ?: 0
            episode = next?.number ?: if (last == Int.MAX_VALUE) last else last + 1
            recording = true
        }, Modifier.testTag("seriesLog")) { Text(stringResource(Res.string.series_log)) }
        TextButton({ editing = true }) { Text(stringResource(Res.string.series_edit)) }
    }
    if (entry.seasons.isEmpty()) Text(stringResource(Res.string.series_empty))
    if (group != null) {
        if (entry.seasons.size > 1) {
            LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Gap)) {
                items(entry.seasons, key = { it.number }) { option ->
                    FilterChip(
                        selected = group.number == option.number,
                        onClick = { openSeason = option.number },
                        label = {
                            Text(if (option.number == 0) stringResource(Res.string.series_specials)
                            else stringResource(Res.string.series_season) + " " + option.number)
                        },
                        modifier = Modifier.testTag("season-" + option.number),
                    )
                }
            }
        }
        var limit by rememberSaveable(group.number) { mutableIntStateOf(20) }
        group.episodes.take(limit).forEach { item ->
            HorizontalDivider()
            val label = if (group.number == 0) stringResource(Res.string.series_special_label, item.number)
            else stringResource(Res.string.series_label, group.number, item.number)
            TextButton({
                season = group.number
                episode = item.number
                recording = true
            }) { Text(label) }
            if (item.progressMinutes > 0) Text(stringResource(Res.string.series_resume, item.progressMinutes))
            if (item.seenWithoutHistory && item.watches.isEmpty()) {
                key(item.id) { ImportedMark { library.clearSeenFlag(item.id) } }
            } else if (!item.watched && item.progressMinutes == 0) {
                Text(stringResource(Res.string.series_unplayed), style = MaterialTheme.typography.bodySmall)
            }
            item.watches.forEach { watch ->
                key(watch.id) {
                    val date = watch.date?.toString() ?: stringResource(Res.string.unknown_date)
                    TextButton({ correctingId = watch.id }, Modifier.testTag("episodeWatchEdit")) {
                        Text(stringResource(Res.string.series_edit_watch_action, date))
                    }
                    if (watch.note.isNotBlank()) Text(watch.note, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (correctingId == watch.id) {
                        EpisodeEditor(library, entry, group.number, item.number, watch) { correctingId = null }
                    }
                }
            }
        }
        if (limit < group.episodes.size) {
            TextButton({ limit += 20 }, Modifier.testTag("moreEpisodes")) { Text(stringResource(Res.string.series_more)) }
        }
    }
    if (editing) SeriesEditor(library, entry) { editing = false }
    if (recording) EpisodeEditor(library, entry, season, episode) { recording = false }
}

@Composable
private fun ImportedMark(clear: suspend () -> Unit) {
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    Text(stringResource(Res.string.seen_no_history))
    TextButton({
        if (!pending) {
            pending = true
            scope.launch {
                try {
                    clear()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    failed = true
                } finally {
                    pending = false
                }
            }
        }
    }, Modifier.testTag("clearEpisodeMark"), enabled = !pending) { Text(stringResource(Res.string.series_clear_mark)) }
    if (failed) Text(stringResource(Res.string.save_error), color = MaterialTheme.colorScheme.error)
}

@Composable
private fun SeriesEditor(library: SeriesLibrary, entry: SeriesEntry?, dismiss: () -> Unit) {
    val original = entry?.details ?: SeriesDraft("")
    val initialRating = original.rating?.let(::ratingText).orEmpty()
    var name by rememberSaveable { mutableStateOf(original.title) }
    var rating by rememberSaveable { mutableStateOf(initialRating) }
    var favorite by rememberSaveable { mutableStateOf(original.favorite) }
    var note by rememberSaveable { mutableStateOf(original.note) }
    val draft = SeriesDraft(name, parseRating(rating.trim()), favorite, note)
    EntryDialog(
        title = stringResource(if (entry == null) Res.string.series_add else Res.string.series_edit),
        dirty = original != draft || rating != initialRating,
        valid = name.isNotBlank() && (rating.isBlank() || draft.rating != null),
        onDismiss = dismiss,
        onSave = {
            if (entry == null) library.addSeries(draft)
            else library.editSeries(entry.id, draft)
        },
    ) {
        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth().testTag("seriesTitle"),
            label = { Text(stringResource(Res.string.series_name)) }, singleLine = true)
        RatingField(rating) { rating = it }
        FavoriteField(favorite) { favorite = it }
        OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(),
            label = { Text(stringResource(Res.string.series_note)) }, maxLines = 5)
    }
}

@Composable
private fun EpisodeEditor(
    library: SeriesLibrary,
    entry: SeriesEntry,
    initialSeason: Int,
    initialEpisode: Int,
    original: Watch? = null,
    dismiss: () -> Unit,
) {
    val today = Clock.System.todayIn(TimeZone.currentSystemDefault())
    var season by rememberSaveable { mutableStateOf(initialSeason.toString()) }
    var episode by rememberSaveable { mutableStateOf(initialEpisode.toString()) }
    var complete by rememberSaveable { mutableStateOf(true) }
    val initialDate = (original?.date ?: today).toString()
    val initialUnknown = original != null && original.date == null
    var dateText by rememberSaveable { mutableStateOf(initialDate) }
    var unknown by rememberSaveable { mutableStateOf(initialUnknown) }
    var note by rememberSaveable { mutableStateOf(original?.note.orEmpty()) }
    val seasonNo = season.toIntOrNull() ?: -1
    val episodeNo = episode.toIntOrNull() ?: -1
    val current = entry.seasons.firstOrNull { it.number == seasonNo }?.episodes?.firstOrNull { it.number == episodeNo }
    val start = current?.progressMinutes?.takeIf { it > 0 }?.toString().orEmpty()
    var minutes by rememberSaveable(seasonNo, episodeNo) { mutableStateOf(start) }
    val position = minutes.toIntOrNull() ?: -1
    val date = if (unknown) null else runCatching { LocalDate.parse(dateText.trim()) }.getOrNull()
    val validDate = unknown || (date != null && isValidEventDate(date, today))
    val validEpisode = seasonNo >= 0 && episodeNo >= 1
    EntryDialog(
        title = stringResource(if (original == null) Res.string.series_log else Res.string.series_edit_watch),
        dirty = seasonNo != initialSeason || episodeNo != initialEpisode || !complete ||
            unknown != initialUnknown || dateText != initialDate || note != original?.note.orEmpty() || minutes != start,
        valid = validEpisode && (if (complete) validDate else position >= 0),
        onDismiss = dismiss,
        onSave = {
            when {
                original != null -> library.editEpisodeWatch(original.id, WatchDraft(date, note.trim()))
                complete -> library.recordEpisode(entry.id, seasonNo, episodeNo, WatchDraft(date, note.trim()))
                else -> library.saveProgress(entry.id, seasonNo, episodeNo, position)
            }
        },
    ) {
        Text(entry.details.title)
        if (original != null) {
            Text(
                if (seasonNo == 0) stringResource(Res.string.series_special_label, episodeNo)
                else stringResource(Res.string.series_label, seasonNo, episodeNo),
            )
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                OutlinedTextField(season, { season = it }, Modifier.weight(1f),
                    label = { Text(stringResource(Res.string.series_season)) }, singleLine = true)
                OutlinedTextField(episode, { episode = it }, Modifier.weight(1f).testTag("seriesEpisode"),
                    label = { Text(stringResource(Res.string.series_number)) }, singleLine = true)
            }
            Text(stringResource(if (validEpisode) Res.string.series_special else Res.string.series_bad_number))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                FilterChip(complete, { complete = true }, { Text(stringResource(Res.string.series_complete)) })
                FilterChip(!complete, { complete = false }, { Text(stringResource(Res.string.series_progress)) })
            }
        }
        if (complete) {
            if (original == null && current?.watched == true) Text(stringResource(Res.string.series_again))
            if (!unknown) {
                OutlinedTextField(dateText, { dateText = it }, Modifier.fillMaxWidth().testTag("seriesDate"),
                    label = { Text(stringResource(Res.string.watched_on)) }, singleLine = true, isError = !validDate)
                if (!validDate) Text(stringResource(Res.string.date_error), color = MaterialTheme.colorScheme.error)
            }
            FilterChip(unknown, { unknown = !unknown }, { Text(stringResource(Res.string.unknown_date)) })
            OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth().testTag("episodeWatchNote"),
                label = { Text(stringResource(Res.string.watch_note)) }, maxLines = 5)
        } else {
            OutlinedTextField(minutes, { minutes = it }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(Res.string.series_position)) }, singleLine = true)
            if (position < 0) Text(stringResource(Res.string.series_bad_minutes))
        }
    }
}
