package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.testTag
import app.momently.media.Listen
import app.momently.media.MAX_MUSIC_CREDITS
import app.momently.media.MAX_MUSIC_LABEL
import app.momently.media.MusicLibrary
import app.momently.media.RecordingSelection
import app.momently.media.MusicRelease
import app.momently.media.Song
import app.momently.media.SongDraft
import app.momently.media.workKey
import app.momently.media.isValidEventDate
import app.momently.media.validMusicDetails
import app.momently.media.MediaKind
import app.momently.resources.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock

@Composable
internal fun MusicShelf(library: MusicLibrary, request: OpenEntry?) {
    var view by rememberSaveable { mutableStateOf(MusicView.Albums) }
    val active = when {
        request == null -> view
        request.id.startsWith("album:") -> MusicView.Albums
        request.id.startsWith("artist:") -> MusicView.Artists
        else -> MusicView.Songs
    }
    val states = rememberSaveableStateHolder()
    val tabs = @Composable { MusicTabs(active) { view = it } }
    states.SaveableStateProvider(active.name) {
        if (active == MusicView.Songs) {
            SongShelf(library, request?.let { target ->
                OpenEntry(target.id) { view = MusicView.Songs; target.consumed() }
            }, tabs)
        } else MusicDirectory(library, active, tabs, request?.let { target ->
            OpenEntry(target.id) { view = active; target.consumed() }
        })
    }
}

@Composable
internal fun Song.songCaption(album: String, date: LocalDate?): ShelfCaption {
    val release = album.ifBlank { stringResource(Res.string.music_single) }
    val status = if (date == null) stringResource(
        if (listens.isEmpty()) Res.string.shelf_unplayed else Res.string.shelves_listened,
    ) else null
    return ShelfCaption(listOfNotNull(details.artist, release, status).joinToString(" · "), details.rating, details.favorite, date)
}

@Composable
private fun SongShelf(library: MusicLibrary, request: OpenEntry?, tabs: @Composable () -> Unit) {
    var adding by rememberSaveable { mutableStateOf(false) }
    var nextTrack by remember { mutableStateOf<Pair<String, String>?>(null) }
    RecordShelf(
        kind = MediaKind.MUSIC,
        tabs = tabs,
        request = request,
        records = library.songs,
        id = { it.id },
        title = { it.details.title },
        activity = { song -> song.listens.firstOrNull()?.date },
        caption = { song, date -> song.songCaption(song.details.album, date) },
        rating = { it.details.rating },
        metricLabel = stringResource(Res.string.shelf_listen_count), metric = { it.listens.size.toLong() },
        filters = listOf(
            ShelfFilter<Song>(stringResource(Res.string.shelves_listened)) { it.listens.isNotEmpty() },
            ShelfFilter<Song>(stringResource(Res.string.filter_favorites), ShelfFacet.Favorite) { it.details.favorite },
            ShelfFilter<Song>(stringResource(Res.string.shelves_rated), ShelfFacet.Rating) { it.details.rating != null },
            ShelfFilter<Song>(stringResource(Res.string.shelf_unrated), ShelfFacet.Rating) { it.details.rating == null },
            ShelfFilter<Song>(stringResource(Res.string.shelf_unplayed)) { it.listens.isEmpty() },
        ),
        matches = { song, term -> song.matches(term) },
        addLabel = stringResource(Res.string.music_add),
        onAdd = { adding = true },
        addDialog = { entries, created ->
            if (adding) UnifiedAdd(MediaKind.MUSIC, Res.string.music_add, { adding = false }, created,
                local = { term ->
                    entries.filter { it.matches(term) }.map {
                        AddMatch(it.id, it.details.title, it.details.artist + " · " + it.details.album)
                    }
                }) { saved, close -> MusicEditor(library, null, entries, saved, onDismiss = close) }
        },
    ) { song, entries, select ->
        // RecordShelf keys details by song. Carry the chosen release across one track jump
        // without changing which album opens on subsequent independent visits.
        val album by rememberSaveable(song.id) { mutableStateOf(nextTrack?.takeIf { it.first == song.id }?.second) }
        SideEffect { nextTrack = null }
        MusicDetails(library, song, entries, album) { track, release ->
            nextTrack = track.id to release
            select(track)
        }
    }
}

@Composable
internal fun MusicDetails(
    library: MusicLibrary, song: Song, entries: List<Song>, albumContext: String?, select: (Song, String) -> Unit,
) {
    var editing by rememberSaveable { mutableStateOf(false) }
    var logging by rememberSaveable { mutableStateOf(false) }
    var editingListenId by rememberSaveable { mutableStateOf<String?>(null) }
    val draft = song.details
    val listens = song.listens
    var history by rememberSaveable { mutableStateOf(true) }
    ExperienceCard(MediaKind.MUSIC, listens.size, listens.firstOrNull()?.date, "musicListen") { logging = true }
    ExperienceHistory(MediaKind.MUSIC, listens.size, "musicHistory", history) { history = !history }
    if (listens.isEmpty()) Text(stringResource(Res.string.music_empty),
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (history && listens.isNotEmpty()) {
        var limit by rememberSaveable { mutableIntStateOf(3) }
        ShelfRows {
            listens.take(limit).forEachIndexed { index, listen ->
                key(listen.id) {
                    if (index > 0) HorizontalDivider()
                    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp).testTag("listen-" + listen.id)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(listen.date.toString(), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                            StitchTextButton({ editingListenId = listen.id }, Modifier.testTag("listenEdit")) {
                                Text(stringResource(Res.string.music_edit_listen))
                            }
                        }
                        if (listen.note.isNotBlank()) Text(listen.note, Modifier.padding(bottom = 8.dp),
                            style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            if (limit < listens.size) StitchTextButton({ limit += 20 }, Modifier.testTag("musicMoreHistory")) {
                Text(stringResource(Res.string.record_more))
            }
        }
    }
    StitchTextButton({ editing = true }, Modifier.testTag("musicEdit")) { Text(stringResource(Res.string.music_edit)) }
    if (draft.note.isNotBlank()) Text(draft.note, Modifier.testTag("songReview"))
    if (draft.collaborators.isNotEmpty()) {
        Text(stringResource(Res.string.music_guests), style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(draft.collaborators.joinToString(" · "), Modifier.testTag("musicGuestNames"))
    }
    if (draft.genre.isNotBlank()) {
        Text(stringResource(Res.string.music_genre) + " · " + draft.genre, Modifier.testTag("musicGenreValue"),
            style = MaterialTheme.typography.bodyMedium)
    }
    MusicReleases(library, song, albumContext) { albumId ->
        key(albumId) { AlbumTracks(song, entries, albumId) { select(it, albumId) } }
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
private fun AlbumTracks(current: Song, entries: List<Song>, albumId: String, select: (Song) -> Unit) {
    val tracks = remember(entries, albumId) {
        entries.filter { it.onAlbum(albumId) != null }.sortedWith(trackOrder { it.onAlbum(albumId) })
    }
    var limit by rememberSaveable { mutableIntStateOf(12) }
    Text(stringResource(Res.string.shelves_tracks) + "  ·  " + tracks.size, style = MaterialTheme.typography.titleMedium)
    ShelfRows {
        tracks.take(limit).forEachIndexed { index, track ->
            if (index > 0) HorizontalDivider()
            val active = current.id == track.id
            Surface(
                selected = active, onClick = { select(track) },
                modifier = Modifier.fillMaxWidth().testTag("track-" + track.id),
                color = if (active) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surfaceContainerLowest,
            ) {
                Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(checkNotNull(track.onAlbum(albumId)).trackLabel(), fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelMedium)
                    Column(Modifier.weight(1f)) {
                        Text(track.details.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (track.details.artist != current.onAlbum(albumId)?.artist) {
                            Text(track.details.artist, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (track.details.favorite) StitchIcon(Glyph.Heart, Modifier.size(16.dp), MaterialTheme.colorScheme.tertiary)
                    StitchIcon(if (active) Glyph.Check else Glyph.ChevronRight, Modifier.size(16.dp))
                }
            }
        }
    }
    if (tracks.size > limit) StitchTextButton({ limit += 12 }) { Text(stringResource(Res.string.shelves_more_tracks)) }
}

@Composable
internal fun MusicEditor(
    library: MusicLibrary, song: Song?, known: List<Song> = emptyList(),
    created: (String) -> Unit = {},
    requireAlbum: Boolean = false,
    release: MusicRelease? = null,
    onDismiss: () -> Unit,
) {
    val add = LocalAddDraft.current
    val source = rememberDraftSource(add?.source)
    val matching = duplicateContext(source.value, song?.id, known.isEmpty())
    val candidates = if (song == null) known else remember(library) { library.songs }.collectAsState(emptyList()).value
    val original = song?.details ?: SongDraft(add?.title.orEmpty(),
        release?.artist ?: add?.artist.orEmpty(), release?.album.orEmpty())
    var title by rememberSaveable { mutableStateOf(original.title) }
    var artist by rememberSaveable { mutableStateOf(original.artist) }
    var album by rememberSaveable { mutableStateOf(original.album) }
    var genre by rememberSaveable { mutableStateOf(original.genre) }
    var credits by rememberSaveable { mutableStateOf(original.collaborators.joinToString("\n")) }
    var disc by rememberSaveable { mutableStateOf(original.disc?.toString().orEmpty()) }
    var track by rememberSaveable { mutableStateOf(original.track?.toString().orEmpty()) }
    var rating by rememberSaveable { mutableStateOf(original.rating?.let(::ratingText).orEmpty()) }
    var favorite by rememberSaveable { mutableStateOf(original.favorite) }
    var note by rememberSaveable { mutableStateOf(original.note) }
    val position = track.trim().toIntOrNull()
    val score = parseRating(rating.trim())
    val guests = remember(credits) { credits.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList() }
    val discNumber = disc.trim().toIntOrNull()
    val draft = SongDraft(title, artist, album, position, score, favorite, note, genre, discNumber, guests)
    val badDisc = disc.isNotBlank() && (album.isBlank() || discNumber == null || discNumber < 1)
    val badGuests = !validMusicDetails(artist, album, "", null, guests)
    val artistProfiles by remember(library) { library.artists }.collectAsState(emptyList())
    val albums by remember(library) { library.albums }.collectAsState(emptyList())
    val people = artistProfiles.filter { it.name == artist.trim() }
    var artistKey by rememberSaveable(artist) { mutableStateOf(release?.artistId ?: song?.artistId?.takeIf { artist == original.artist }) }
    val main = artistKey ?: people.singleOrNull()?.id
    val editions = albums.filter { it.artistId == main && it.title == album.trim() && (!it.trashed || song?.albumId == it.id) }
    var albumKey by rememberSaveable(artist, album, main) {
        mutableStateOf(release?.albumId ?: song?.albumId?.takeIf { album == original.album && main == song.artistId })
    }
    val target = albumKey ?: editions.singleOrNull()?.id
    val previousGuests = song?.details?.collaborators.orEmpty().zip(song?.collaboratorIds.orEmpty()).toMap()
    val guestSelections = remember { mutableStateMapOf<String, String>() }
    val ambiguousGuests = guests.associateWith { name -> artistProfiles.filter { it.name == name } }.filterValues { it.size > 1 }
    val selections = previousGuests + guestSelections
    val resolved = (people.size < 2 || main != null) && (editions.size < 2 || target != null) &&
        ambiguousGuests.keys.all { selections[it] != null }
    val releaseConflict = song?.releases?.any { it.albumId == target } == true
    val badGenre = !validMusicDetails(artist, album, genre.trim(), null, emptyList())
    val badTrack = track.isNotBlank() && (album.isBlank() || position == null || position < 1)
    val badRating = rating.isNotBlank() && score == null

    EntryDialog(
        title = stringResource(when {
            release != null -> Res.string.stitch_album_track
            requireAlbum -> Res.string.stitch_album_add
            song == null -> Res.string.music_add
            else -> Res.string.music_edit
        }),
        dirty = draft != original || badTrack || badRating || badDisc || source.value != add?.source ||
            song != null && (main != song.artistId || target != song.albumId || guestSelections.isNotEmpty()),
        valid = matching.ready && resolved && title.isNotBlank() && artist.isNotBlank() && (!requireAlbum || album.isNotBlank()) &&
            !badTrack && !badRating && !badDisc && !badGuests && !badGenre && !releaseConflict,
        onDismiss = onDismiss,
        findDuplicate = {
            if (song != null && draft.workKey() == original.workKey() &&
                (main == null || main == song.artistId) && (target == null || target == song.albumId)) null
            else duplicateSong(candidates.filter {
                matching.source != null || ((people.size < 2 || main == it.artistId) &&
                    (editions.size < 2 || target == it.albumId))
            }, draft, matching)
        },
        onSave = {
            val saved = library.saveRecording(song?.id, draft, RecordingSelection(main, target, selections), source.value)
            if (song == null) created(saved)
        },
    ) {
        if (requireAlbum) {
            Text(stringResource(if (release == null) Res.string.catalog_track_hint else Res.string.stitch_track_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (song == null && add?.source == null) DraftSource(MediaKind.MUSIC, title, source) { title = it }
        val edit = EditCandidateDetails()
        StitchTextField(
            album, { album = it }, Modifier.fillMaxWidth().testTag("musicAlbum"), singleLine = true,
            readOnly = release != null,
            label = { Text(stringResource(if (requireAlbum) Res.string.stitch_album_name else Res.string.music_album)) },
        )
        if (edit || title.isBlank()) StitchTextField(
            title, { title = it }, Modifier.fillMaxWidth().testTag("musicTitle"),
            singleLine = true, label = { Text(stringResource(Res.string.music_title)) },
        )
        StitchTextField(
            artist, { artist = it }, Modifier.fillMaxWidth().testTag("musicArtist"),
            singleLine = true, readOnly = release != null, label = { Text(stringResource(Res.string.music_main_artist)) },
        )
        if (release == null && people.size > 1) ArtistChoices(people, main) { artistKey = it }
        if (release == null && editions.size > 1) AlbumChoices(editions, target) { albumKey = it }
        if (edit || badGuests || badDisc || badGenre || badTrack || ambiguousGuests.isNotEmpty()) {
            ambiguousGuests.forEach { (name, options) ->
                ArtistChoices(options, selections[name]) { guestSelections[name] = it }
            }
            StitchTextField(
                credits, { credits = it }, Modifier.fillMaxWidth().testTag("musicGuests"), minLines = 2, maxLines = 6,
                isError = badGuests, label = { Text(stringResource(Res.string.music_guests)) },
                supportingText = {
                    Text(if (badGuests) stringResource(Res.string.music_guests_invalid, MAX_MUSIC_CREDITS, MAX_MUSIC_LABEL)
                        else stringResource(Res.string.music_guests_hint))
                },
            )
            StitchTextField(
                genre, { genre = it }, Modifier.fillMaxWidth().testTag("musicGenre"), singleLine = true,
                label = { Text(stringResource(Res.string.music_genre)) }, isError = badGenre,
            )
            if (badGenre) Text(stringResource(Res.string.music_genre_invalid, MAX_MUSIC_LABEL), color = MaterialTheme.colorScheme.error)
            StitchTextField(
                disc, { disc = it }, Modifier.fillMaxWidth().testTag("musicDisc"), singleLine = true, isError = badDisc,
                label = { Text(stringResource(Res.string.music_disc)) },
            )
            if (badDisc) Text(stringResource(Res.string.music_disc_error), color = MaterialTheme.colorScheme.error)
            StitchTextField(
                track, { track = it }, Modifier.fillMaxWidth().testTag("musicTrack"), singleLine = true, isError = badTrack,
                label = { Text(stringResource(Res.string.music_track)) },
            )
            if (badTrack) Text(stringResource(Res.string.music_track_error), color = MaterialTheme.colorScheme.error)
        }
        RatingField(rating) { rating = it }
        FavoriteField(favorite) { favorite = it }
        StitchTextField(
            note, { note = it }, Modifier.fillMaxWidth().testTag("musicReview"), minLines = 2,
            label = { Text(stringResource(Res.string.music_note)) },
        )
    }
}

@Composable
internal fun MusicListenDialog(
    library: MusicLibrary,
    song: Song,
    original: Listen?,
    onDismiss: () -> Unit,
) {
    key(song.id, original?.id) {
        ListenForm(song.details.title, song.details.artist, song.listens, original, false, onDismiss) { date, note ->
            if (original == null) library.logListen(song.id, date, note)
            else library.editListen(original.id, date, note)
        }
    }
}

@Composable
internal fun ListenForm(
    title: String, subtitle: String, listens: List<Listen>, original: Listen?, album: Boolean,
    dismiss: () -> Unit, save: suspend (LocalDate, String) -> Unit,
) {
    val today = Clock.System.todayIn(TimeZone.currentSystemDefault())
    val initialDate = rememberSaveable { (original?.date ?: today).toString() }
    var dateText by rememberSaveable { mutableStateOf(initialDate) }
    var note by rememberSaveable { mutableStateOf(original?.note.orEmpty()) }
    val date = runCatching { LocalDate.parse(dateText.trim()) }.getOrNull()
    val valid = date != null && isValidEventDate(date, today)
    EntryDialog(
        title = stringResource(when {
            original != null -> Res.string.music_edit_listen
            album -> Res.string.catalog_log
            else -> Res.string.record_listen
        }),
        dirty = note != original?.note.orEmpty() || dateText != initialDate,
        valid = valid,
        onDismiss = dismiss,
        onSave = { save(requireNotNull(date), note) },
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        StitchTextField(
            dateText, { dateText = it }, Modifier.fillMaxWidth().testTag(if (album) "albumListenDay" else "listenDay"),
            singleLine = true, isError = !valid, label = { Text(stringResource(Res.string.music_date)) },
        )
        if (!valid) Text(stringResource(Res.string.date_error), color = MaterialTheme.colorScheme.error)
        if (original == null && valid && listens.any { it.date == date }) {
            Text(stringResource(Res.string.music_repeat), Modifier.testTag("repeatListen"), color = MaterialTheme.colorScheme.primary)
        }
        StitchTextField(
            note, { note = it }, Modifier.fillMaxWidth().testTag(if (album) "albumListenNote" else "listenNote"), minLines = 2,
            label = { Text(stringResource(Res.string.record_note)) },
        )
    }
}
