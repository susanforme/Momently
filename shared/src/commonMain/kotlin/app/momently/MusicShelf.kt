package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import app.momently.media.Listen
import app.momently.media.MusicLibrary
import app.momently.media.Song
import app.momently.media.SongDraft
import app.momently.media.isValidEventDate
import app.momently.media.MediaKind
import app.momently.resources.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock

@Composable
internal fun MusicShelf(library: MusicLibrary, request: OpenEntry?) {
    var adding by rememberSaveable { mutableStateOf(false) }
    RecordShelf(
        request = request,
        records = library.songs,
        id = { it.id },
        title = { it.details.title },
        subtitle = { song ->
            val draft = song.details
            draft.artist + "  ·  " + draft.album.ifBlank { stringResource(Res.string.music_single) }
        },
        favorite = { it.details.favorite },
        matches = { song, term -> song.matches(term) },
        addLabel = stringResource(Res.string.music_add),
        onAdd = { adding = true },
    ) { song ->
        key(song.id) { MusicDetails(library, song) }
    }
    if (adding) MusicEditor(library, null) { adding = false }
}

@Composable
private fun MusicDetails(library: MusicLibrary, song: Song) {
    EntryMetadata(MediaKind.MUSIC, song.id, song.details.title)
    var editing by rememberSaveable { mutableStateOf(false) }
    var logging by rememberSaveable { mutableStateOf(false) }
    var editingListenId by rememberSaveable { mutableStateOf<String?>(null) }
    val draft = song.details
    Text(draft.artist, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
    Text(
        listOfNotNull(
            draft.album.ifBlank { stringResource(Res.string.music_single) },
            draft.track?.let { stringResource(Res.string.music_track_value, it) },
        ).joinToString("  ·  "),
    )
    Text(
        stringResource(Res.string.my_rating) + "  ·  " +
            (draft.rating?.let { ratingText(it) + " / 10" } ?: stringResource(Res.string.unrated_label)),
    )
    if (draft.note.isNotBlank()) Text(draft.note)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
        Button({ logging = true }, Modifier.testTag("musicListen")) {
            Text(stringResource(Res.string.music_log))
        }
        OutlinedButton({ editing = true }, Modifier.testTag("musicEdit")) {
            Text(stringResource(Res.string.music_edit))
        }
    }
    Text(
        stringResource(Res.string.music_history) + "  ·  " + song.listens.size,
        style = MaterialTheme.typography.titleMedium,
    )
    if (song.listens.isEmpty()) Text(stringResource(Res.string.music_empty))
    var limit by rememberSaveable { mutableIntStateOf(25) }
    song.listens.take(limit).forEach { listen ->
        HorizontalDivider()
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(listen.date.toString(), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            TextButton({ editingListenId = listen.id }, Modifier.testTag("listenEdit")) {
                Text(stringResource(Res.string.music_edit_listen))
            }
        }
        if (listen.note.isNotBlank()) Text(listen.note)
    }
    if (limit < song.listens.size) {
        TextButton({ limit += 25 }) { Text(stringResource(Res.string.music_more)) }
    }
    if (editing) MusicEditor(library, song) { editing = false }
    if (logging) MusicListenDialog(library, song, null) { logging = false }
    editingListenId?.let { id ->
        song.listens.firstOrNull { it.id == id }?.let { listen ->
            MusicListenDialog(library, song, listen) { editingListenId = null }
        }
    }
}

@Composable
private fun MusicEditor(library: MusicLibrary, song: Song?, onDismiss: () -> Unit) {
    val original = song?.details ?: SongDraft("", "")
    var title by rememberSaveable { mutableStateOf(original.title) }
    var artist by rememberSaveable { mutableStateOf(original.artist) }
    var album by rememberSaveable { mutableStateOf(original.album) }
    var track by rememberSaveable { mutableStateOf(original.track?.toString().orEmpty()) }
    var rating by rememberSaveable { mutableStateOf(original.rating?.let(::ratingText).orEmpty()) }
    var favorite by rememberSaveable { mutableStateOf(original.favorite) }
    var note by rememberSaveable { mutableStateOf(original.note) }
    val position = track.trim().toIntOrNull()
    val score = parseRating(rating.trim())
    val draft = SongDraft(title, artist, album, position, score, favorite, note)
    val badTrack = track.isNotBlank() && (album.isBlank() || position == null || position < 1)
    val badRating = rating.isNotBlank() && score == null

    EntryDialog(
        title = stringResource(if (song == null) Res.string.music_add else Res.string.music_edit),
        dirty = draft != original || badTrack || badRating,
        valid = title.isNotBlank() && artist.isNotBlank() && !badTrack && !badRating,
        onDismiss = onDismiss,
        onSave = {
            if (song == null) library.addSong(draft) else library.editSong(song.id, draft)
        },
    ) {
        OutlinedTextField(
            title, { title = it }, Modifier.fillMaxWidth().testTag("musicTitle"),
            singleLine = true, label = { Text(stringResource(Res.string.music_title)) },
        )
        OutlinedTextField(
            artist, { artist = it }, Modifier.fillMaxWidth().testTag("musicArtist"),
            singleLine = true, label = { Text(stringResource(Res.string.music_artist)) },
        )
        OutlinedTextField(
            album, { album = it }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(stringResource(Res.string.music_album)) },
        )
        OutlinedTextField(
            track, { track = it }, Modifier.fillMaxWidth(), singleLine = true, isError = badTrack,
            label = { Text(stringResource(Res.string.music_track)) },
        )
        if (badTrack) Text(stringResource(Res.string.music_track_error), color = MaterialTheme.colorScheme.error)
        RatingField(rating) { rating = it }
        FavoriteField(favorite) { favorite = it }
        OutlinedTextField(
            note, { note = it }, Modifier.fillMaxWidth(), minLines = 2,
            label = { Text(stringResource(Res.string.music_note)) },
        )
    }
}

@Composable
private fun MusicListenDialog(
    library: MusicLibrary,
    song: Song,
    original: Listen?,
    onDismiss: () -> Unit,
) {
    val today = Clock.System.todayIn(TimeZone.currentSystemDefault())
    val initialDate = (original?.date ?: today).toString()
    var dateText by rememberSaveable { mutableStateOf(initialDate) }
    var note by rememberSaveable { mutableStateOf(original?.note.orEmpty()) }
    val date = runCatching { LocalDate.parse(dateText.trim()) }.getOrNull()
    val valid = date != null && isValidEventDate(date, today)
    EntryDialog(
        title = stringResource(if (original == null) Res.string.music_log else Res.string.music_edit_listen),
        dirty = note != original?.note.orEmpty() || dateText != initialDate,
        valid = valid,
        onDismiss = onDismiss,
        onSave = {
            if (original == null) library.logListen(song.id, requireNotNull(date), note)
            else library.editListen(original.id, requireNotNull(date), note)
        },
    ) {
        Text(song.details.title, style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(
            dateText, { dateText = it }, Modifier.fillMaxWidth().testTag("listenDay"), singleLine = true, isError = !valid,
            label = { Text(stringResource(Res.string.music_date)) },
        )
        if (!valid) Text(stringResource(Res.string.date_error), color = MaterialTheme.colorScheme.error)
        if (original == null && valid && song.listens.any { it.date == date }) {
            Text(stringResource(Res.string.music_repeat), color = MaterialTheme.colorScheme.primary)
        }
        OutlinedTextField(
            note, { note = it }, Modifier.fillMaxWidth().testTag("listenNote"), minLines = 2,
            label = { Text(stringResource(Res.string.music_listen_note)) },
        )
    }
}
