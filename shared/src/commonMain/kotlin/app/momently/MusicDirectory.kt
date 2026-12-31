package app.momently

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import app.momently.media.MediaKind
import app.momently.media.MediaRef
import app.momently.media.MusicAlbum
import app.momently.media.MusicArtist
import app.momently.media.MusicLibrary
import app.momently.media.MusicRelease
import app.momently.media.Song
import app.momently.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

internal enum class MusicView(val label: StringResource) {
    Albums(Res.string.music_albums),
    Songs(Res.string.music_songs),
    Artists(Res.string.music_artists),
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
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!compact) Text(MediaKind.MUSIC.label(), Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        val width = if (compact) Modifier.fillMaxWidth() else Modifier
        Row(width.clip(PanelShape).background(colors.surfaceContainerLow)
            .padding(2.dp).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            MusicView.entries.forEach { view ->
                val selected = view == active
                val cell = if (compact) Modifier.weight(1f) else Modifier
                Box(cell.clip(MaterialTheme.shapes.small)
                    .background(if (selected) colors.surfaceContainerLowest else colors.surfaceContainerLow)
                    .testTag("music" + view.name).selectable(selected, role = Role.Tab) { switch(view) }
                    .heightIn(min = if (compact) 44.dp else 28.dp)
                    .padding(horizontal = if (compact) 2.dp else 8.dp), contentAlignment = Alignment.Center) {
                    Text(stringResource(view.label), color = if (selected) colors.onSurface else colors.onSurfaceVariant,
                        style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

internal data class MusicGroup(
    val id: String, val title: String, val artist: String?, val songs: List<Song>,
    val album: MusicAlbum? = null, val person: MusicArtist? = null,
) {
    val listens = songs.sumOf { it.listens.size }
    val latest = listOfNotNull(
        album?.listens?.firstOrNull()?.date, songs.mapNotNull { it.listens.firstOrNull()?.date }.maxOrNull(),
    ).maxOrNull()
    val representative = songs.firstOrNull { it.albumId == id } ?: songs.firstOrNull()
    val key = (if (artist == null) "artist-" else "album-") + id
    val coverRef get() = MediaRef(MediaKind.MUSIC, representative?.id ?: key)

    fun albumCaption(status: String? = null) = ShelfCaption(
        listOfNotNull(artist, album?.edition?.takeIf(String::isNotBlank), status).joinToString(" · "),
        album?.rating, album?.favorite == true, if (status != null) null else latest, useArtwork = representative?.albumId == id,
    )
}

private class MusicIndex(songs: List<Song>, releases: List<MusicAlbum>, people: List<MusicArtist>) {
    private val order = compareBy<MusicGroup> { it.title.lowercase() }.thenBy { it.artist }.thenBy { it.id }
    private val byRelease = songs.flatMap { song -> song.allReleases.map { it.albumId to song } }
        .groupBy({ it.first }, { it.second })
    val albums = releases.filter { !it.trashed && (it.independent || it.id in byRelease) }.map { album ->
        val tracks = byRelease[album.id].orEmpty()
        MusicGroup(album.id, album.title, album.artist, tracks.sortedWith(trackOrder { it.onAlbum(album.id) }), album)
    }.sortedWith(order)
    private val byArtist = songs.flatMap { song ->
        (listOf(song.artistId) + song.collaboratorIds).map { it to song }
    }.groupBy({ it.first }, { it.second })
    private val owners = albums.mapNotNull { it.album?.artistId }.toSet()
    val artists = people.filter { it.independent || it.id in byArtist || it.id in owners }.map { artist ->
        MusicGroup(artist.id, artist.name, null, byArtist[artist.id].orEmpty()
            .sortedWith(compareBy<Song> { it.details.title.lowercase() }.thenBy { it.id }), person = artist)
    }.sortedWith(order)
}

@Composable
internal fun MusicDirectory(library: MusicLibrary, view: MusicView, tabs: @Composable () -> Unit, request: OpenEntry?) {
    RecordFeed(library.songs) { entries ->
        RecordFeed(remember(library) { library.artists }) { artists ->
            RecordFeed(remember(library) { library.albums }) { albums ->
                DirectoryContent(library, view, tabs, request, entries, artists, albums)
            }
        }
    }
}

@Composable
private fun DirectoryContent(
    library: MusicLibrary, view: MusicView, tabs: @Composable () -> Unit, request: OpenEntry?,
    entries: List<Song>, people: List<MusicArtist>, releases: List<MusicAlbum>,
) {
    var artistId by rememberSaveable { mutableStateOf<String?>(null) }
    var albumId by rememberSaveable { mutableStateOf<String?>(null) }
    var songId by rememberSaveable { mutableStateOf<String?>(null) }
    // Track changes replace the current song, not the group or row that opened the detail.
    var originSong by rememberSaveable { mutableStateOf<String?>(null) }
    var songAlbum by rememberSaveable { mutableStateOf<String?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var addingTo by rememberSaveable { mutableStateOf<String?>(null) }
    var created by rememberSaveable { mutableStateOf<String?>(null) }
    var createdAlbum by rememberSaveable { mutableStateOf<String?>(null) }
    var choosingTrack by rememberSaveable { mutableStateOf(false) }
    var logging by rememberSaveable { mutableStateOf<String?>(null) }
    val returning = remember { ShelfReturnFocus() }
    val browsing = rememberShelfBrowsing("directory-" + view.name)
    val states = rememberSaveableStateHolder()
    val searchFocus = remember { FocusRequester() }
    val nested = songId != null || albumId != null || artistId != null
    val margin = if (LocalShellCompact.current) 16.dp else 24.dp
    fun back() {
        when {
            choosingTrack -> choosingTrack = false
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
    LaunchedEffect(request?.id) {
        if (request != null) {
            songId = null
            artistId = request.id.removePrefix("artist:").takeIf { view == MusicView.Artists }
            albumId = request.id.removePrefix("album:").takeIf { view == MusicView.Albums }
            request.consumed()
        }
    }
    val groupTabs = @Composable {
        val compact = LocalShellCompact.current
        Row(if (compact) Modifier.fillMaxWidth() else Modifier,
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(if (compact) Modifier.weight(1f) else Modifier) { tabs() }
            MusicCatalogActions(library, view, people, releases, entries, browsing) { createdAlbum = it }
        }
    }
    Column(Modifier.fillMaxSize()) {
        val index = remember(entries, people, releases) { MusicIndex(entries, releases, people) }
        val song = entries.firstOrNull { it.id == songId }
        val group = if (albumId != null) index.albums.firstOrNull { it.id == albumId }
            else index.artists.firstOrNull { it.id == artistId }
        val searchable = !nested && (view == MusicView.Artists || index.albums.isNotEmpty())
        ShelfSearchTarget(searchFocus, searchable)
        val destination = index.albums.firstOrNull { it.id == addingTo }
        if (adding || destination != null) {
            val release = destination?.album?.let { MusicRelease(it.id, it.artistId, it.artist, it.title, null, null) }
            UnifiedAdd(MediaKind.MUSIC, if (release == null) Res.string.stitch_album_add else Res.string.stitch_album_track,
                dismiss = { adding = false; addingTo = null },
                open = { songId = it }, onCreated = { created = it },
                local = { term ->
                    entries.filter { it.matches(term) }.map {
                        AddMatch(it.id, it.details.title, it.details.artist + " · " + it.details.album)
                    }
                }) { saved, close ->
                MusicEditor(library, null, entries, saved, requireAlbum = true, release = release, onDismiss = close)
            }
        } else if (addingTo != null) LaunchedEffect(addingTo) { addingTo = null }
        LaunchedEffect(entries, releases, created, createdAlbum) {
            val release = createdAlbum ?: created?.let { id -> entries.firstOrNull { it.id == id }?.albumId }
                ?: return@LaunchedEffect
            if (releases.none { it.id == release }) return@LaunchedEffect
            if (albumId != release) browsing.reset()
            albumId = release
            created = null
            createdAlbum = null
        }
        Box(Modifier.fillMaxSize().onPreviewKeyEvent {
            if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when {
                it.key == Key.Escape && nested -> back()
                searchable && it.key == Key.F && (it.isCtrlPressed || it.isMetaPressed) -> searchFocus.requestFocus()
                else -> return@onPreviewKeyEvent false
            }
            true
        }) {
            val behind = if (nested) Modifier.clearAndSetSemantics {}.focusProperties { canFocus = false } else Modifier
            Box(Modifier.fillMaxSize().then(behind).behindPage(song == null && group != null)) {
                if (view == MusicView.Albums) {
                    MusicAlbumShelf(index.albums, browsing, searchFocus, returning, groupTabs, albumId, { albumId = it }, { adding = true })
                } else {
                    ArtistDirectory(index.artists, browsing, searchFocus, returning, groupTabs, nested) { artistId = it }
                }
            }
            if (song != null) key(song.id) {
                ShelfDrawer(song.details.title, stringResource(Res.string.music_songs), ::back, "musicDirectoryBack", true) {
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(margin),
                        verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        val info = song.details
                        val album = songAlbum?.let { song.onAlbum(it)?.album } ?: info.album
                        ShelfIdentity(MediaRef(MediaKind.MUSIC, song.id), info.title, song.songCaption(album, null))
                        MusicDetails(library, song, entries, songAlbum) { track, release ->
                            songAlbum = release
                            songId = track.id
                        }
                        HorizontalDivider()
                        EntryMetadata(MediaKind.MUSIC, song.id, info.title)
                    }
                }
            } else if (group != null) key(group.key) {
                val albums = remember(index, group) {
                    if (group.artist != null) emptyList() else {
                        // An alternate release may belong to a different artist with the same name.
                        val appearances = group.songs.filter { group.id in it.collaboratorIds }
                            .flatMap { track -> track.allReleases.map { it.albumId } }.toSet()
                        index.albums.filter { it.id in appearances || it.album?.artistId == group.id }
                    }
                }
                if (group.person != null) states.SaveableStateProvider(group.key) {
                    returning.Fallback(searchFocus, false) { key ->
                        albums.any { it.key == key } || group.songs.any { "directorySong-" + it.id == key }
                    }
                    MusicArtistBoard(library, group.person, group.songs, albums, people, entries, returning,
                        ::back, { albumId = it }) {
                        originSong = it
                        songAlbum = null
                        songId = it
                    }
                } else states.SaveableStateProvider(group.key) {
                    val editions = remember(index, group) {
                        index.albums.filter { it.title == group.title && it.album?.artistId == group.album?.artistId }
                    }
                    returning.Fallback(searchFocus, false) { key -> group.songs.any { "directorySong-" + it.id == key } }
                    MusicAlbumBoard(library, group, editions, people, entries, returning, choosingTrack, ::back,
                        { addingTo = group.id }, { id ->
                            // A save can finish before the album flow emits the new edition.
                            if (releases.any { it.id == id }) albumId = id else createdAlbum = id
                        }, {
                            if (!choosingTrack && group.songs.size == 1) logging = group.songs.single().id
                            else choosingTrack = !choosingTrack
                        }) {
                        if (choosingTrack) logging = it else {
                            originSong = it
                            songAlbum = albumId
                            songId = it
                        }
                    }
                }
                val target = group.songs.firstOrNull { it.id == logging }
                if (target != null) key(target.id) {
                    MusicListenDialog(library, target, null) {
                        logging = null
                        choosingTrack = false
                    }
                } else if (logging != null) LaunchedEffect(logging) { logging = null }
            } else if (nested) LaunchedEffect(songId, albumId, artistId) {
                logging = null
                back()
            }
        }
    }
}

@Composable
private fun ArtistDirectory(
    groups: List<MusicGroup>, browsing: ShelfBrowsing, focus: FocusRequester,
    returning: ShelfReturnFocus, tabs: @Composable () -> Unit, nested: Boolean, open: (String) -> Unit,
) {
    val field = browsing.field
    val query = field.text.toString()
    val compact = LocalShellCompact.current
    val visible = remember(groups, query) {
        val term = query.trim()
        groups.filter { group ->
            group.title.contains(term, true) || group.person?.aliases?.any { it.contains(term, true) } == true ||
                group.songs.any { it.matches(term) }
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = if (compact) 16.dp else 24.dp)) {
        if (compact) {
            Text(MediaKind.MUSIC.label(), Modifier.padding(vertical = 12.dp).semantics { heading() },
                style = MaterialTheme.typography.headlineMedium)
            Box(Modifier.padding(bottom = 12.dp)) { ShellCategories() }
        }
        Box(Modifier.padding(top = if (compact) 0.dp else 16.dp)) { tabs() }
        StitchSearch(field, stringResource(Res.string.music_directory_search),
            Modifier.fillMaxWidth().padding(vertical = 12.dp).focusRequester(focus).testTag("musicDirectorySearch"))
        if (!nested) returning.Fallback(focus, true) { key -> visible.any { it.key == key } }
        if (visible.isEmpty()) {
            Text(stringResource(if (query.isNotBlank()) Res.string.music_no_matches else Res.string.music_no_artists),
                Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else key(query) {
            LazyColumn(Modifier.fillMaxSize()) {
                items(visible, key = { it.key }) { row -> GroupRow(row, returning) { open(row.id) } }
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
        val representative = row.representative
        val art = Modifier.size(52.dp).clip(MaterialTheme.shapes.medium)
        if (row.person?.avatar != null) {
            ArtistPortrait(row.person, art)
        } else if (representative != null && (row.artist == null || representative.albumId == row.id)) {
            MediaArtwork(MediaRef(MediaKind.MUSIC, representative.id), representative.details.title, art)
        } else ArtworkFallback(MediaKind.MUSIC, row.title, art)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(row.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (row.artist != null) Text(row.albumCaption().subtitle, style = MaterialTheme.typography.bodyMedium)
            row.person?.let { Text(it.disambiguation(), style = MaterialTheme.typography.labelMedium) }
            Text(stringResource(Res.string.music_collection_counts, row.songs.size, row.listens),
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        StitchIcon(Glyph.ChevronRight, tint = colors.onSurfaceVariant)
    }
    HorizontalDivider()
}
