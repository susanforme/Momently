package app.momently

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.momently.media.*
import app.momently.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun MusicArtistBoard(
    library: MusicLibrary, person: MusicArtist, songs: List<Song>, albums: List<MusicGroup>,
    people: List<MusicArtist>, entries: List<Song>, returning: ShelfReturnFocus,
    close: () -> Unit, openAlbum: (String) -> Unit, openSong: (String) -> Unit,
) {
    ShelfDetail(close, blocksRail = false)
    val compact = LocalShellCompact.current
    val colors = MaterialTheme.colorScheme
    val title = stringResource(Res.string.board_artist, person.name)
    var editing by rememberSaveable { mutableStateOf(false) }
    var correcting by rememberSaveable { mutableStateOf(false) }
    var correction by rememberSaveable { mutableStateOf<String?>(null) }
    val editions = remember(albums) {
        albums.groupBy { requireNotNull(it.album).artistId to it.title }.values.toList()
    }
    Surface(Modifier.fillMaxSize().semantics { paneTitle = title }.testTag("artistBoard"), color = colors.surfaceContainerLowest) {
        Column {
            BoardHeader(title, "musicDirectoryBack", close, showSearch = true) {
                if (albums.isNotEmpty() || songs.isNotEmpty()) {
                    StitchOutlinedButton({ correcting = !correcting }, Modifier.testTag("correctArtist"),
                        shape = BoardShape, contentPadding = PaddingValues(horizontal = 10.dp)) {
                        Text(stringResource(if (correcting) Res.string.cancel_label else Res.string.board_correct))
                    }
                }
            }
            LazyColumn(Modifier.widthIn(max = 1024.dp).fillMaxSize().testTag("artistScroll"),
                contentPadding = PaddingValues(if (compact) 16.dp else 24.dp),
                verticalArrangement = Arrangement.spacedBy(if (compact) 16.dp else 24.dp)) {
                item {
                    val content = @Composable {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            val portrait = Modifier.size(if (compact) 56.dp else 64.dp).clip(CircleShape)
                            if (person.avatar != null) ArtistPortrait(person, portrait)
                            else ArtworkFallback(MediaKind.MUSIC, person.name, portrait)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    itemVerticalAlignment = Alignment.CenterVertically) {
                                    Text(person.name, style = if (compact) MaterialTheme.typography.titleMedium
                                        else MaterialTheme.typography.headlineMedium)
                                    BoardLabel("#" + person.id.take(8), mono = true)
                                    if (person.source.isNotBlank()) BoardLabel(person.source)
                                }
                                if (person.aliases.isNotEmpty()) Text(stringResource(Res.string.board_aliases,
                                    person.aliases.joinToString(" · ")), style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant)
                                if (person.bio.isNotBlank()) Text(person.bio, style = MaterialTheme.typography.bodyMedium)
                                Text(stringResource(Res.string.board_totals, songs.size,
                                    songs.sumOf { it.listens.size }, albums.sumOf { requireNotNull(it.album).listens.size }),
                                    Modifier.testTag("musicTotals"), style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant)
                            }
                            val edit = stringResource(Res.string.catalog_artist_edit)
                            StitchIconButton({ editing = true }, Modifier.testTag("editArtist").semantics { contentDescription = edit }) {
                                StitchIcon(Glyph.Edit, Modifier.size(18.dp))
                            }
                        }
                    }
                    if (compact) content() else BoardCard(Modifier.fillMaxWidth()) { content() }
                }
                if (correcting) item {
                    Text(stringResource(Res.string.board_correct_help), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.bodyMedium)
                }
                if (editions.isNotEmpty()) {
                    if (!compact) item { BoardHeading(stringResource(Res.string.board_releases)) }
                    items(editions, key = { it.first().key }) { rows ->
                        ArtistReleaseCard(library, rows, people, entries, returning, correcting, openAlbum)
                    }
                }
                if (songs.isNotEmpty()) item { BoardHeading(stringResource(Res.string.music_songs)) }
                items(songs, key = { "track-" + it.id }) { song ->
                    val tag = "directorySong-" + song.id
                    Row(returning.item(tag).fillMaxWidth().testTag(tag).clickable(role = Role.Button) {
                        if (correcting) correction = song.id else openSong(song.id)
                    }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(song.details.title, style = MaterialTheme.typography.titleSmall)
                            Text((listOf(song.details.artist) + song.details.collaborators + song.details.album)
                                .filter(String::isNotBlank).joinToString(" · "), color = colors.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall)
                        }
                        if (song.details.favorite) StitchIcon(Glyph.Heart, Modifier.size(16.dp))
                        Text(if (correcting) stringResource(Res.string.board_correct_song)
                            else stringResource(Res.string.music_listens_count, song.listens.size),
                            style = MaterialTheme.typography.labelMedium)
                        StitchIcon(if (correcting) Glyph.Edit else Glyph.ChevronRight, Modifier.size(16.dp))
                    }
                    HorizontalDivider()
                }
            }
        }
    }
    if (editing) ArtistForm(library, person, entries, { editing = false })
    songs.firstOrNull { it.id == correction }?.let { MusicEditor(library, it, entries) { correction = null } }
}

@Composable
private fun ArtistReleaseCard(
    library: MusicLibrary, rows: List<MusicGroup>, people: List<MusicArtist>, entries: List<Song>,
    returning: ShelfReturnFocus, correcting: Boolean, open: (String) -> Unit,
) {
    var selected by rememberSaveable { mutableStateOf(rows.first().id) }
    var menu by remember { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var logging by rememberSaveable { mutableStateOf<String?>(null) }
    val row = rows.firstOrNull { it.id == selected } ?: rows.first()
    val album = requireNotNull(row.album)
    val compact = LocalShellCompact.current
    BoardCard(Modifier.fillMaxWidth()) {
        val identity = @Composable { modifier: Modifier ->
            Row(returning.item(row.key).then(modifier).testTag(row.key).clip(BoardShape).clickable(role = Role.Button) {
                open(album.id)
            }, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val art = Modifier.size(if (compact) 80.dp else 96.dp).clip(BoardShape)
                if (row.representative?.albumId == album.id) MediaArtwork(row.coverRef, album.title, art)
                else ArtworkFallback(MediaKind.MUSIC, album.title, art)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                        Text(album.title, style = if (compact) MaterialTheme.typography.titleMedium
                            else MaterialTheme.typography.titleLarge)
                        if (row.songs.isEmpty()) BoardLabel(stringResource(Res.string.board_no_tracks))
                    }
                    val credits = remember(row) {
                        (listOf(album.artist) + row.songs.flatMap { listOf(it.details.artist) + it.details.collaborators })
                            .distinct().joinToString(" × ")
                    }
                    Text(listOf(credits, album.edition).filter(String::isNotBlank).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
                        itemVerticalAlignment = Alignment.CenterVertically) {
                        if (album.rating != null) StitchIcon(Glyph.Star, Modifier.size(14.dp), MaterialTheme.colorScheme.secondary)
                        BoardLabel(album.rating?.let { stringResource(Res.string.board_album_rating, personalRatingScale.label(it)) }
                            ?: stringResource(Res.string.shelf_unrated), mono = true)
                        Text(stringResource(Res.string.board_album_plays, album.listens.size),
                            style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
        val actions = @Composable { wide: Boolean ->
            if (rows.size > 1) Box {
                StitchOutlinedButton({ menu = true }, Modifier.testTag("editionMenu-" + album.id), shape = BoardShape) {
                    Text(stringResource(Res.string.board_switch_edition, rows.size))
                }
                StitchMenu(menu, { menu = false }) {
                    for (version in rows) StitchMenuItem({
                        Text(listOfNotNull(version.album?.edition?.takeIf(String::isNotBlank), "#" + version.id.take(8))
                            .joinToString(" · "))
                    }, { selected = version.id; menu = false }, Modifier.testTag("pickEdition-" + version.id))
                }
            }
            StitchButton({ if (correcting) editing = album.id else logging = album.id },
                Modifier.then(if (wide) Modifier else Modifier.fillMaxWidth()).heightIn(min = if (wide) 36.dp else 48.dp)
                    .testTag((if (correcting) "fixArtist-" else "listenAlbum-") + album.id), shape = BoardShape) {
                Text(stringResource(if (correcting) Res.string.board_correct_album else Res.string.catalog_log))
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth >= 760.dp * layoutFontScale) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    identity(Modifier.weight(1f))
                    actions(true)
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    identity(Modifier.fillMaxWidth())
                    actions(false)
                }
            }
        }
    }
    if (editing == album.id) AlbumForm(library, album, people, entries) { editing = null }
    if (logging == album.id) AlbumListenForm(library, album, null) { logging = null }
}
