package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.momently.media.MediaRef
import app.momently.media.MediaKind
import app.momently.media.ProviderId
import kotlinx.coroutines.flow.catch
import app.momently.media.MAX_MUSIC_LABEL
import app.momently.media.MusicLibrary
import app.momently.media.RecordingSelection
import app.momently.media.MusicRelease
import app.momently.media.Song
import app.momently.media.validReleaseLabel
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

@Composable
private fun ReleaseRow(content: @Composable () -> Unit, action: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < 240.dp * layoutFontScale) {
            Column(Modifier.fillMaxWidth()) {
                content()
                action()
            }
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { content() }
                action()
            }
        }
    }
}

@Composable
internal fun MusicReleases(
    library: MusicLibrary, song: Song, albumContext: String?, tracks: @Composable (String) -> Unit,
) {
    var selected by rememberSaveable(song.id, albumContext) { mutableStateOf(albumContext) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var removing by remember { mutableStateOf<MusicRelease?>(null) }
    val albums by remember(library) { library.albums }.collectAsState(emptyList())
    val editions = remember(albums) { albums.associateBy { it.id } }
    val visible = song.allReleases.filter { editions[it.albumId]?.trashed != true }
    val active = visible.firstOrNull { it.albumId == selected } ?: visible.firstOrNull()
    ReleaseRow({
        Text(stringResource(Res.string.release_title), style = MaterialTheme.typography.titleMedium)
    }) {
        StitchTextButton({ adding = true }, Modifier.testTag("musicReleaseAdd")) {
            StitchIcon(Glyph.Plus)
            Text(stringResource(Res.string.release_add))
        }
    }
    if (active != null) {
        ShelfRows {
            visible.forEachIndexed { index, release ->
                if (index > 0) HorizontalDivider()
                val primary = release.albumId == song.albumId
                val current = release == active
                ReleaseRow({
                    Surface(
                        selected = current, onClick = { selected = release.albumId },
                        modifier = Modifier.fillMaxWidth().testTag("musicRelease-" + release.albumId),
                        color = if (current) MaterialTheme.colorScheme.surfaceContainerLow
                            else MaterialTheme.colorScheme.surfaceContainerLowest,
                    ) {
                        Row(Modifier.heightIn(min = 48.dp).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(release.album, style = MaterialTheme.typography.titleSmall)
                                val label = listOfNotNull(
                                    if (primary) stringResource(Res.string.release_primary) else null, release.artist,
                                    editions[release.albumId]?.edition?.takeIf(String::isNotBlank),
                                    if (release.disc != null || release.track != null) release.trackLabel() else null,
                                ).joinToString(" · ")
                                Text(label, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            StitchIcon(if (current) Glyph.Check else Glyph.ChevronRight, Modifier.size(18.dp))
                        }
                    }
                }) {
                    if (!primary) {
                        val unlink = stringResource(Res.string.release_unlink_target, release.album, release.artist)
                        StitchTextButton({ removing = release }, Modifier.testTag("releaseUnlink-" + release.albumId)
                            .semantics { contentDescription = unlink }) {
                            Text(stringResource(Res.string.metadata_unlink))
                        }
                    }
                }
            }
        }
        tracks(active.albumId)
    }
    if (adding) ReleaseEditor(library, song) { adding = false }
    removing?.let { release ->
        if (release in song.releases) ConfirmReleaseRemoval(library, song, release) { removing = null }
        else LaunchedEffect(release) { removing = null }
    }
}

@Composable
private fun ReleaseEditor(library: MusicLibrary, song: Song, dismiss: () -> Unit) {
    var artist by rememberSaveable { mutableStateOf(song.details.artist) }
    var album by rememberSaveable { mutableStateOf("") }
    var disc by rememberSaveable { mutableStateOf("") }
    var track by rememberSaveable { mutableStateOf("") }
    val sources = LocalSources.current
    val links by remember(song.id, sources.store) {
        sources.store.links(MediaRef(MediaKind.MUSIC, song.id)).catch { emit(emptyList()) }
    }.collectAsState(emptyList())
    val recording = links.singleOrNull { it.provider == ProviderId.MUSICBRAINZ }?.externalId
    var expected by rememberSaveable(song.id) { mutableStateOf<String?>(null) }
    val outdated = expected != null && expected != recording
    val edited = artist != song.details.artist || album.isNotEmpty() || disc.isNotEmpty() || track.isNotEmpty()
    val badArtist = artist.isNotBlank() && !validReleaseLabel(artist.trim())
    val badAlbum = album.isNotBlank() && !validReleaseLabel(album.trim())
    val discNumber = disc.trim().toIntOrNull()
    val position = track.trim().toIntOrNull()
    val badDisc = disc.isNotBlank() && (discNumber ?: 0) < 1
    val badTrack = track.isNotBlank() && (position ?: 0) < 1
    val artists by remember(library) { library.artists }.collectAsState(emptyList())
    val albums by remember(library) { library.albums }.collectAsState(emptyList())
    val people = artists.filter { it.name == artist.trim() }
    var chosenArtist by rememberSaveable(artist) { mutableStateOf(song.artistId.takeIf { artist == song.details.artist }) }
    val person = chosenArtist ?: people.singleOrNull()?.id
    val editions = albums.filter { it.artistId == person && !it.trashed && it.title == album.trim() }
    var chosenAlbum by rememberSaveable(artist, album, person) { mutableStateOf<String?>(null) }
    val edition = chosenAlbum ?: editions.singleOrNull()?.id
    val resolved = (people.size < 2 || person != null) && (editions.size < 2 || edition != null)
    val duplicate = if (edition != null) song.onAlbum(edition) != null else
        editions.isEmpty() && song.hasAlbum(artist, album) && chosenArtist == song.artistId
    EntryDialog(
        title = stringResource(Res.string.release_add),
        dirty = edited,
        valid = resolved && !outdated && artist.isNotBlank() && album.isNotBlank() && !badArtist && !badAlbum && !badDisc && !badTrack && !duplicate,
        onDismiss = dismiss,
        onSave = { library.attachRelease(song.id, artist, album, discNumber, position, RecordingSelection(person, edition), expected) },
    ) {
        Text(stringResource(Res.string.release_help))
        if (expected != null) {
            Text(stringResource(if (outdated) Res.string.release_changed else Res.string.release_review),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = if (outdated) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            StitchTextButton({
                expected = null
                album = ""
                artist = song.details.artist
                disc = ""
                track = ""
            }, Modifier.testTag("resetRelease")) { Text(stringResource(Res.string.release_reset)) }
        } else if (recording != null && !edited) key(recording) {
            RecordingReleasePicker(sources.service, recording) { release, place ->
                expected = recording
                album = release.album
                artist = release.artist
                disc = place.disc.toString()
                track = place.track.toString()
            }
        }
        StitchTextField(artist, { artist = it }, Modifier.fillMaxWidth().testTag("releaseArtist"),
            singleLine = true, label = { Text(stringResource(Res.string.release_artist)) }, isError = badArtist)
        StitchTextField(album, { album = it }, Modifier.fillMaxWidth().testTag("releaseAlbum"),
            singleLine = true, label = { Text(stringResource(Res.string.release_album)) }, isError = badAlbum || duplicate)
        if (people.size > 1) ArtistChoices(people, person) { chosenArtist = it }
        if (editions.size > 1) AlbumChoices(editions, edition) { chosenAlbum = it }
        if (badArtist || badAlbum) Text(stringResource(Res.string.release_invalid, MAX_MUSIC_LABEL),
            color = MaterialTheme.colorScheme.error)
        if (duplicate) Text(stringResource(Res.string.release_conflict), color = MaterialTheme.colorScheme.error)
        StitchTextField(disc, { disc = it }, Modifier.fillMaxWidth().testTag("releaseDisc"),
            singleLine = true, label = { Text(stringResource(Res.string.music_disc)) }, isError = badDisc)
        if (badDisc) Text(stringResource(Res.string.music_disc_error), color = MaterialTheme.colorScheme.error)
        StitchTextField(track, { track = it }, Modifier.fillMaxWidth().testTag("releaseTrack"),
            singleLine = true, label = { Text(stringResource(Res.string.music_track)) }, isError = badTrack)
        if (badTrack) Text(stringResource(Res.string.music_track_error), color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun ConfirmReleaseRemoval(library: MusicLibrary, song: Song, release: MusicRelease, dismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    StitchAlertDialog(
        scrollBody = false,
        onDismissRequest = { if (!saving) dismiss() },
        title = { Text(stringResource(Res.string.release_remove)) },
        text = {
            Column(Modifier.testTag("releasePrompt").verticalScroll(rememberScrollState())) {
                Text(stringResource(Res.string.release_remove_prompt, song.details.title, release.album, release.artist))
                if (failed) Text(stringResource(Res.string.save_error),
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            StitchTextButton(dismiss, Modifier.testTag("releaseCancel"), enabled = !saving) {
                Text(stringResource(Res.string.cancel_label))
            }
        },
        confirmButton = {
            StitchTextButton({
                if (!saving) {
                    saving = true
                    scope.launch {
                        try {
                            library.removeRelease(song.id, release)
                            dismiss()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            failed = true
                        } finally {
                            saving = false
                        }
                    }
                }
            }, Modifier.testTag("releaseConfirm"), enabled = !saving) { Text(stringResource(Res.string.release_remove)) }
        },
    )
}
