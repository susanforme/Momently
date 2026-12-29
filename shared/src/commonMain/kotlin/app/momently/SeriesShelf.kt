package app.momently

import androidx.compose.foundation.layout.*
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
    val details = entry.details
    Text(stringResource(Res.string.series_count, entry.watchedCount))
    details.rating?.let { Text(stringResource(Res.string.my_rating) + "  " + ratingText(it) + " / 10") }
    if (details.favorite) Text(stringResource(Res.string.favorite_label), color = MaterialTheme.colorScheme.primary)
    if (details.note.isNotBlank()) Text(details.note)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
        Button({
            val last = entry.seasons.lastOrNull { it.number > 0 }
            season = last?.number ?: 1
            val recent = last?.episodes?.lastOrNull()
            episode = when {
                recent == null -> 1
                recent.progressMinutes > 0 || recent.number == Int.MAX_VALUE -> recent.number
                else -> recent.number + 1
            }
            recording = true
        }, Modifier.testTag("seriesLog")) { Text(stringResource(Res.string.series_log)) }
        TextButton({ editing = true }) { Text(stringResource(Res.string.series_edit)) }
    }
    if (entry.seasons.isEmpty()) Text(stringResource(Res.string.series_empty))
    entry.seasons.forEach { group ->
        group.episodes.forEach { item ->
            HorizontalDivider()
            val label = if (group.number == 0) stringResource(Res.string.series_special_label, item.number)
            else stringResource(Res.string.series_label, group.number, item.number)
            TextButton({
                season = group.number
                episode = item.number
                recording = true
            }) { Text(label) }
            if (item.progressMinutes > 0) Text(stringResource(Res.string.series_resume, item.progressMinutes))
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
    }
    if (editing) SeriesEditor(library, entry) { editing = false }
    if (recording) EpisodeEditor(library, entry, season, episode) { recording = false }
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
            if (original == null && !current?.watches.isNullOrEmpty()) Text(stringResource(Res.string.series_again))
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
