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
import androidx.compose.ui.focus.focusProperties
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
import app.momently.media.MusicAlbum
import app.momently.media.MusicArtist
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
    Row(Modifier.widthIn(max = 440.dp).fillMaxWidth().clip(PanelShape).background(colors.surfaceContainerLow)
        .padding(4.dp).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        MusicView.entries.forEach { view ->
            val selected = view == active
            Box(Modifier.weight(1f).clip(MaterialTheme.shapes.medium)
                .background(if (selected) colors.surfaceContainerLowest else colors.surfaceContainerLow)
                .testTag("music" + view.name).selectable(selected, role = Role.Tab) { switch(view) }
                .heightIn(min = if (compact) 48.dp else 32.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(view.label), color = if (selected) colors.onSurface else colors.onSurfaceVariant,
                    style = MaterialTheme.typography.labelLarge)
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
        tabs()
        MusicCatalogActions(library, view, people, releases, entries) { createdAlbum = it }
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
            Box(Modifier.fillMaxSize().then(behind)) {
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
                val label = stringResource(when {
                    choosingTrack -> Res.string.stitch_album_log_choose
                    group.artist == null -> Res.string.music_artists
                    else -> Res.string.stitch_album_details
                })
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
                } else ShelfDrawer(group.title, label, ::back, "musicDirectoryBack", choosingTrack || artistId != null) {
                    states.SaveableStateProvider(group.key) {
                        returning.Fallback(searchFocus, false) { key ->
                            albums.any { it.key == key } || group.songs.any { "directorySong-" + it.id == key }
                        }
                        Box(Modifier.weight(1f).padding(horizontal = margin)) {
                            GroupDetails(library, people, entries, group, albums, returning, choosingTrack, { addingTo = group.id }, { albumId = it }) {
                                if (choosingTrack) {
                                    logging = it
                                } else {
                                    originSong = it
                                    songAlbum = albumId
                                    songId = it
                                }
                            }
                        }
                        if (group.artist != null && group.songs.isNotEmpty()) {
                            HorizontalDivider()
                            OutlinedButton({
                                if (!choosingTrack && group.songs.size == 1) logging = group.songs.single().id
                                else choosingTrack = !choosingTrack
                            }, Modifier.fillMaxWidth().padding(horizontal = margin, vertical = 12.dp)
                                .heightIn(min = 48.dp).testTag("albumLog"), shape = PanelShape) {
                                Text(stringResource(if (choosingTrack) Res.string.cancel_label else Res.string.catalog_log_track))
                            }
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
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(MediaKind.MUSIC.label(), Modifier.weight(1f).padding(vertical = 12.dp).semantics { heading() },
                style = if (compact) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge)
            CompactDetailSearch()
        }
        if (compact) Box(Modifier.padding(bottom = 12.dp)) { ShellCategories() }
        tabs()
        OutlinedTextField(
            query, { field.setTextAndPlaceCursorAtEnd(it) }, Modifier.fillMaxWidth().padding(vertical = 12.dp)
                .focusRequester(focus).testTag("musicDirectorySearch"),
            label = { Text(stringResource(Res.string.music_directory_search)) }, shape = PanelShape, singleLine = true,
            leadingIcon = { StitchIcon(Glyph.Search) },
        )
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

@Composable
private fun GroupDetails(
    library: MusicLibrary, people: List<MusicArtist>, entries: List<Song>,
    group: MusicGroup, albums: List<MusicGroup>, returning: ShelfReturnFocus, choosingTrack: Boolean,
    addTrack: () -> Unit, openAlbum: (String) -> Unit, openSong: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Column(Modifier.padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (group.artist != null) {
                    val status = stringResource(if (group.album?.listens.isNullOrEmpty()) Res.string.album_not_logged
                        else Res.string.album_logged)
                    ShelfIdentity(group.coverRef, group.title, group.albumCaption(status))
                } else {
                    Text(group.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineLarge)
                }
                if (group.artist == null) Text(stringResource(Res.string.music_collection_counts, group.songs.size, group.listens),
                    Modifier.testTag("musicTotals"), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (!choosingTrack) item {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MusicProfile(library, people, entries, group)
            }
        }
        if (albums.isNotEmpty()) {
            item { Text(stringResource(Res.string.music_albums), style = MaterialTheme.typography.titleMedium) }
            items(albums, key = { it.key }) { album -> GroupRow(album, returning) { openAlbum(album.id) } }
        }
        item {
            if (group.artist != null) Text(stringResource(Res.string.music_collection_counts, group.songs.size, group.listens),
                Modifier.testTag("musicTotals"), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stringResource(if (group.artist == null) Res.string.music_songs else Res.string.shelves_tracks),
                    Modifier.padding(vertical = 12.dp), style = MaterialTheme.typography.titleMedium)
                if (group.artist != null && !choosingTrack) {
                    TextButton(addTrack, Modifier.testTag("albumAddTrack")) {
                        StitchIcon(Glyph.Plus, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(Res.string.stitch_album_track))
                    }
                }
            }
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
                if (song.details.favorite) {
                    val favorite = stringResource(Res.string.favorite_label)
                    StitchIcon(Glyph.Heart, Modifier.size(16.dp).semantics { contentDescription = favorite }, colors.tertiary)
                }
                Text(stringResource(Res.string.music_listens_count, song.listens.size),
                    style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                StitchIcon(if (choosingTrack) Glyph.Plus else Glyph.ChevronRight, Modifier.size(16.dp), colors.onSurfaceVariant)
            }
            HorizontalDivider()
        }
    }
}
