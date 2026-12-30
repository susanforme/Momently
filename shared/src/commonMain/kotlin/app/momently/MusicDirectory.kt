package app.momently

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import app.momently.media.MediaKind
import app.momently.media.MediaRef
import app.momently.media.MusicLibrary
import app.momently.media.MusicRelease
import app.momently.media.Song
import app.momently.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

internal enum class MusicView(val label: StringResource) {
    Songs(Res.string.music_songs),
    Artists(Res.string.music_artists),
    Albums(Res.string.music_albums),
}

private object MusicDetailPage : NavigationEventInfo()

internal val albumTrackOrder = trackOrder { it.primaryRelease }

internal fun trackOrder(release: (Song) -> MusicRelease?) = compareBy<Song> { release(it)?.disc ?: 1 }
    .thenBy { release(it)?.track == null }
    .thenBy { release(it)?.track }.thenBy { it.details.title }.thenBy { it.id }

@Composable
internal fun MusicRelease.trackLabel(): String {
    val track = this.track?.toString()?.padStart(2, '0') ?: "–"
    val disc = this.disc ?: return track
    return stringResource(Res.string.music_disc_label, disc) + " · " + track
}

@Composable
internal fun MusicTabs(active: MusicView, switch: (MusicView) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val compact = LocalShellCompact.current
    Row(Modifier.padding(horizontal = if (compact) 16.dp else 24.dp).padding(top = 12.dp)
        .widthIn(max = 440.dp).fillMaxWidth().clip(PanelShape).background(colors.surfaceContainerLow)
        .padding(4.dp).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        MusicView.entries.forEach { view ->
            val selected = view == active
            Box(Modifier.weight(1f).clip(MaterialTheme.shapes.medium)
                .background(if (selected) colors.surfaceContainerLowest else colors.surfaceContainerLow)
                .testTag("music" + view.name).selectable(selected, role = Role.Tab) { switch(view) }
                .heightIn(min = if (compact) 40.dp else 32.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(view.label), color = if (selected) colors.onSurface else colors.onSurfaceVariant,
                    style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

private data class MusicGroup(val id: String, val title: String, val artist: String?, val songs: List<Song>) {
    val listens = songs.sumOf { it.listens.size }
    val key = (if (artist == null) "artist-" else "album-") + id
}

private class MusicIndex(songs: List<Song>) {
    private val order = compareBy<MusicGroup> { it.title.lowercase() }.thenBy { it.artist }.thenBy { it.id }
    val albums = songs.flatMap { song -> song.allReleases.map { it.albumId to song } }
        .groupBy({ it.first }, { it.second }).map { (id, tracks) ->
            val release = checkNotNull(tracks.first().onAlbum(id))
            val order = if (tracks.all { it.albumId == id }) albumTrackOrder else trackOrder { it.onAlbum(id) }
            MusicGroup(id, release.album, release.artist, tracks.sortedWith(order))
        }.sortedWith(order)
    val artists = songs.flatMap { song ->
        val guests = song.collaboratorIds.zip(song.details.collaborators)
        (listOf(song.artistId to song.details.artist) + guests).map { it to song }
    }.groupBy({ it.first }, { it.second }).map { (artist, tracks) ->
        MusicGroup(artist.first, artist.second, null,
            tracks.sortedWith(compareBy<Song> { it.details.title.lowercase() }.thenBy { it.id }))
    }.sortedWith(order)
}

@Composable
internal fun MusicDirectory(library: MusicLibrary, view: MusicView) {
    var artistId by rememberSaveable { mutableStateOf<String?>(null) }
    var albumId by rememberSaveable { mutableStateOf<String?>(null) }
    var songId by rememberSaveable { mutableStateOf<String?>(null) }
    // Track changes replace the current song, not the group or row that opened the detail.
    var originSong by rememberSaveable { mutableStateOf<String?>(null) }
    var songAlbum by rememberSaveable { mutableStateOf<String?>(null) }
    val returning = remember { ShelfReturnFocus() }
    val field = rememberShelfBrowsing("directory-" + view.name).field
    val query = field.text.toString()
    val states = rememberSaveableStateHolder()
    val searchFocus = remember { FocusRequester() }
    val backFocus = remember { FocusRequester() }
    val nested = songId != null || albumId != null || artistId != null
    ShelfSearchTarget(searchFocus, !nested)
    val margin = if (LocalShellCompact.current) 16.dp else 24.dp
    fun back() {
        when {
            songId != null -> {
                returning.returnTo(originSong?.let { "directorySong-$it" })
                songId = null
                originSong = null
                songAlbum = null
            }
            albumId != null -> {
                returning.returnTo("album-$albumId")
                albumId = null
            }
            else -> {
                returning.returnTo("artist-$artistId")
                artistId = null
            }
        }
    }
    if (LocalNavigationEventDispatcherOwner.current != null) {
        NavigationBackHandler(rememberNavigationEventState(MusicDetailPage), isBackEnabled = nested, onBackCompleted = ::back)
    }
    Column(Modifier.fillMaxSize().padding(horizontal = margin).onPreviewKeyEvent {
        if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when {
            it.key == Key.Escape && nested -> back()
            !nested && it.key == Key.F && (it.isCtrlPressed || it.isMetaPressed) -> searchFocus.requestFocus()
            else -> return@onPreviewKeyEvent false
        }
        true
    }) {
        if (LocalShellCompact.current) Box(Modifier.padding(top = 8.dp)) { ShellCategories() }
        if (nested) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val label = stringResource(Res.string.shell_back)
                IconButton(::back, Modifier.focusRequester(backFocus).testTag("musicDirectoryBack")
                    .semantics { contentDescription = label }) { StitchIcon(Glyph.Back) }
                Text(stringResource(when {
                    songId != null -> Res.string.music_songs
                    albumId != null -> Res.string.music_albums
                    else -> Res.string.music_artists
                }), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            LaunchedEffect(artistId, albumId, songId) { backFocus.requestFocus() }
        } else OutlinedTextField(
            query, { field.setTextAndPlaceCursorAtEnd(it) }, Modifier.fillMaxWidth().padding(vertical = 12.dp)
                .focusRequester(searchFocus).testTag("musicDirectorySearch"),
            label = { Text(stringResource(Res.string.music_directory_search)) }, shape = PanelShape, singleLine = true,
            leadingIcon = { StitchIcon(Glyph.Search) },
        )
        RecordFeed(library.songs) { entries ->
            val index = remember(entries) { MusicIndex(entries) }
            val song = entries.firstOrNull { it.id == songId }
            val group = if (albumId != null) index.albums.firstOrNull { it.id == albumId }
                else index.artists.firstOrNull { it.id == artistId }
            when {
                song != null -> key(song.id) {
                    Column(Modifier.widthIn(max = 680.dp).fillMaxWidth().align(Alignment.CenterHorizontally)
                        .verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        val info = song.details
                        ShelfIdentity(MediaRef(MediaKind.MUSIC, song.id), info.title,
                            ShelfCaption(listOf(info.artist, info.album).filter { it.isNotBlank() }.joinToString(" · "),
                                info.rating, info.favorite, song.listens.firstOrNull()?.date))
                        MusicDetails(library, song, entries, songAlbum) { track, release ->
                            songAlbum = release
                            songId = track.id
                        }
                        HorizontalDivider()
                        EntryMetadata(MediaKind.MUSIC, song.id, info.title)
                    }
                }
                group != null -> states.SaveableStateProvider(group.key) {
                    val albums = remember(index, group) {
                        if (group.artist != null) emptyList() else {
                            val ids = group.songs.flatMap { song -> song.allReleases.map { it.albumId } }.toSet()
                            index.albums.filter { it.id in ids }
                        }
                    }
                    returning.Fallback(backFocus, false) { key ->
                        albums.any { it.key == key } || group.songs.any { "directorySong-" + it.id == key }
                    }
                    GroupDetails(group, albums, returning, { albumId = it }) {
                        originSong = it
                        songAlbum = albumId
                        songId = it
                    }
                }
                nested -> LaunchedEffect(songId, albumId, artistId) { back() }
                else -> states.SaveableStateProvider("index") {
                    val groups = if (view == MusicView.Artists) index.artists else index.albums
                    val visible = remember(index, query) {
                        val term = query.trim()
                        groups.filter { group ->
                            group.title.contains(term, true) || group.artist?.contains(term, true) == true ||
                                group.songs.any { song ->
                                    song.details.genre.contains(term, true) || if (group.artist == null) {
                                        song.allReleases.any { it.album.contains(term, true) || it.artist.contains(term, true) }
                                    } else {
                                        song.details.artist.contains(term, true) || song.details.collaborators.any { it.contains(term, true) }
                                    }
                                }
                        }
                    }
                    returning.Fallback(searchFocus, true) { key -> visible.any { it.key == key } }
                    if (visible.isEmpty()) {
                        Text(stringResource(when {
                            query.isNotBlank() -> Res.string.music_no_matches
                            view == MusicView.Artists -> Res.string.music_no_artists
                            else -> Res.string.music_no_albums
                        }), Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else key(query) {
                        LazyColumn(Modifier.fillMaxSize()) {
                            items(visible, key = { it.key }) { row ->
                                GroupRow(row, returning) {
                                    if (view == MusicView.Artists) artistId = row.id else albumId = row.id
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupRow(row: MusicGroup, returning: ShelfReturnFocus, open: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(returning.item(row.key).fillMaxWidth().testTag(row.key).clickable(role = Role.Button, onClick = open)
        .padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val representative = row.songs.first()
        MediaArtwork(MediaRef(MediaKind.MUSIC, representative.id), representative.details.title,
            Modifier.size(52.dp).clip(MaterialTheme.shapes.medium))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(row.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            row.artist?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            Text(stringResource(Res.string.music_collection_counts, row.songs.size, row.listens),
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        StitchIcon(Glyph.ChevronRight, tint = colors.onSurfaceVariant)
    }
    HorizontalDivider()
}

@Composable
private fun GroupDetails(
    group: MusicGroup, albums: List<MusicGroup>, returning: ShelfReturnFocus,
    openAlbum: (String) -> Unit, openSong: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(group.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineLarge)
                group.artist?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
                Text(stringResource(Res.string.music_collection_counts, group.songs.size, group.listens),
                    Modifier.testTag("musicTotals"), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (albums.isNotEmpty()) {
            item { Text(stringResource(Res.string.music_albums), style = MaterialTheme.typography.titleMedium) }
            items(albums, key = { it.key }) { album -> GroupRow(album, returning) { openAlbum(album.id) } }
        }
        item {
            Text(stringResource(if (group.artist == null) Res.string.music_songs else Res.string.shelves_tracks),
                Modifier.padding(vertical = 12.dp), style = MaterialTheme.typography.titleMedium)
            HorizontalDivider()
        }
        items(group.songs, key = { it.id }) { song ->
            val tag = "directorySong-" + song.id
            Row(returning.item(tag).fillMaxWidth().testTag(tag)
                .clickable(role = Role.Button) { openSong(song.id) }.padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (group.artist != null) {
                    Text(checkNotNull(song.onAlbum(group.id)).trackLabel(),
                        fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelLarge)
                }
                Column(Modifier.weight(1f)) {
                    Text(song.details.title, style = MaterialTheme.typography.titleMedium)
                    if (song.details.collaborators.isNotEmpty() || group.artist != null && group.artist != song.details.artist) {
                        Text((listOf(song.details.artist) + song.details.collaborators).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                    if (group.artist == null) Text(song.details.album.ifBlank { stringResource(Res.string.music_single) },
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                Text(stringResource(Res.string.music_listens_count, song.listens.size),
                    style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                StitchIcon(Glyph.ChevronRight, Modifier.size(16.dp), colors.onSurfaceVariant)
            }
            HorizontalDivider()
        }
    }
}
