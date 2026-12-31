package app.momently

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.momently.media.*
import app.momently.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun MusicAlbumBoard(
    library: MusicLibrary, group: MusicGroup, editions: List<MusicGroup>, people: List<MusicArtist>,
    entries: List<Song>, returning: ShelfReturnFocus, choosing: Boolean, close: () -> Unit,
    addTrack: () -> Unit, openEdition: (String) -> Unit, logTrack: () -> Unit, openSong: (String) -> Unit,
) {
    ShelfDetail(close, blocksRail = choosing)
    val album = requireNotNull(group.album)
    val compact = LocalShellCompact.current
    val colors = MaterialTheme.colorScheme
    val gap = if (compact) 16.dp else 24.dp
    var page by rememberSaveable { mutableIntStateOf(0) }
    var addingEdition by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var logging by rememberSaveable { mutableStateOf(false) }
    Surface(Modifier.fillMaxSize().testTag("albumBoard").semantics { paneTitle = album.title },
        color = colors.surfaceContainerLowest) {
        Column {
            BoardHeader(if (choosing) stringResource(Res.string.stitch_album_log_choose) else album.title,
                "musicDirectoryBack", close) {
                if (choosing) SettingsAction(stringResource(Res.string.cancel_label), "albumLog", click = logTrack)
                else {
                    if (!compact) SettingsAction(stringResource(Res.string.album_board_edit), "editAlbum", Glyph.Edit) {
                        editing = true
                    }
                    SettingsAction(stringResource(Res.string.album_board_log), "logAlbum", Glyph.Plus,
                        filled = true, condensed = true) { logging = true }
                }
            }
            LazyColumn(Modifier.widthIn(max = 1024.dp).fillMaxSize().testTag("albumScroll"),
                contentPadding = PaddingValues(start = gap, end = gap, top = gap, bottom = 88.dp)) {
                if (!choosing) item("identity") {
                    Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                        AlbumIdentity(group, editions.size, compact)
                    }
                    // Keep the full 44 dp touch target; its top inset occupies 10 dp of the section gap.
                    Spacer(Modifier.height(if (compact) 6.dp else gap))
                    AlbumTabs(page, compact) { page = it }
                    Spacer(Modifier.height(if (compact) 12.dp else 16.dp))
                }
                when {
                    choosing || page == 0 -> {
                        item("releases") {
                            if (!choosing) {
                                if (!compact) {
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween) {
                                        Box(Modifier.weight(1f)) { BoardHeading(stringResource(Res.string.album_board_media)) }
                                        SettingsAction(stringResource(Res.string.album_add_version), "albumAddVersion", Glyph.Plus) {
                                            addingEdition = true
                                        }
                                    }
                                    Spacer(Modifier.height(12.dp))
                                }
                                AlbumEditions(group, editions, openEdition)
                            }
                            FlowRow(Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                itemVerticalAlignment = Alignment.CenterVertically) {
                                if (!compact) BoardHeading(stringResource(Res.string.album_board_list))
                                Text(stringResource(Res.string.music_collection_counts, group.songs.size, group.listens),
                                    Modifier.testTag("musicTotals"), style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant)
                                if (!choosing) {
                                    StitchTextButton(addTrack, Modifier.testTag("albumAddTrack")) {
                                        StitchIcon(Glyph.Plus, Modifier.size(16.dp))
                                        Text(stringResource(Res.string.stitch_album_track))
                                    }
                                    if (group.songs.isNotEmpty()) StitchTextButton(logTrack, Modifier.testTag("albumLog")) {
                                        Text(stringResource(Res.string.catalog_log_track))
                                    }
                                }
                            }
                            if (group.songs.isEmpty()) Text(stringResource(Res.string.catalog_empty),
                                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        }
                        itemsIndexed(group.songs, key = { _, song -> song.id }) { index, song ->
                            val tag = "directorySong-" + song.id
                            val edge = PanelShape
                            val top = if (index == 0) edge.topStart else CornerSize(0.dp)
                            val bottom = if (index == group.songs.lastIndex) edge.bottomStart else CornerSize(0.dp)
                            val shape = edge.copy(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
                            Row(returning.item(tag).fillMaxWidth().testTag(tag)
                                .clip(shape).border(1.dp, colors.outlineVariant, shape)
                                .clickable(role = Role.Button) { openSong(song.id) }
                                .heightIn(min = if (compact) 48.dp else 44.dp)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text(requireNotNull(song.onAlbum(group.id)).trackLabel(),
                                    fontFamily = FontFamily.Monospace, color = colors.onSurfaceVariant,
                                    style = MaterialTheme.typography.labelMedium)
                                Column(Modifier.weight(1f)) {
                                    Text(song.details.title, style = MaterialTheme.typography.bodyMedium)
                                    if (song.details.collaborators.isNotEmpty() || album.artist != song.details.artist) {
                                        Text((listOf(song.details.artist) + song.details.collaborators).joinToString(" · "),
                                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                                    }
                                }
                                if (song.details.favorite) {
                                    val favorite = stringResource(Res.string.favorite_label)
                                    StitchIcon(Glyph.Heart, Modifier.size(16.dp).semantics { contentDescription = favorite }, colors.tertiary)
                                }
                                Text(stringResource(Res.string.music_listens_count, song.listens.size),
                                    style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                                StitchIcon(if (choosing) Glyph.Plus else Glyph.ChevronRight, Modifier.size(16.dp), colors.onSurfaceVariant)
                            }
                        }
                    }
                    page == 1 -> item("credits") {
                        AlbumCredits(group, people, compact)
                    }
                    else -> item("profile") {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            MusicProfile(library, people, entries, group)
                        }
                    }
                }
            }
        }
    }
    if (addingEdition) {
        var label by rememberSaveable { mutableStateOf("") }
        val duplicate = editions.any { it.album?.edition?.equals(label.trim(), ignoreCase = true) == true }
        EntryDialog(stringResource(Res.string.album_add_version), label.isNotBlank(),
            validReleaseLabel(label.trim()) && label.isNotBlank() && !duplicate, { addingEdition = false }, {
                val saved = library.saveAlbum(null, AlbumDraft(album.title, album.artistId, label.trim()))
                addingEdition = false
                openEdition(saved)
            }) {
            Text(album.title, style = MaterialTheme.typography.titleMedium)
            StitchTextField(label, { label = it }, Modifier.fillMaxWidth().testTag("albumVersionName"),
                label = { Text(stringResource(Res.string.catalog_edition)) }, singleLine = true,
                isError = label.isNotBlank() && duplicate)
            if (label.isNotBlank() && duplicate) Text(stringResource(Res.string.album_version_exists),
                style = MaterialTheme.typography.bodySmall, color = colors.error)
        }
    }
    if (editing) AlbumForm(library, album, people, entries) { editing = false }
    if (logging) AlbumListenForm(library, album, null) { logging = false }
}

@Composable
private fun AlbumIdentity(group: MusicGroup, count: Int, compact: Boolean) {
    val album = requireNotNull(group.album)
    val colors = MaterialTheme.colorScheme
    Row(horizontalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 24.dp)) {
        val artwork = Modifier.size(if (compact) 96.dp else 160.dp).shadow(1.dp, PanelShape).clip(PanelShape)
        if (group.representative?.albumId == album.id) MediaArtwork(group.coverRef, group.title, artwork)
        else ArtworkFallback(MediaKind.MUSIC, group.title, artwork)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val title = @Composable {
                Text(group.title, Modifier.semantics { heading() },
                    style = if (compact) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineLarge,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            val credits = @Composable {
                Text(listOf(album.edition, album.artist).filter(String::isNotBlank).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            if (compact) {
                title()
                credits()
            }
            FlowRow(Modifier.padding(top = if (compact) 2.dp else 0.dp),
                horizontalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                if (!compact) title()
                Text(stringResource(if (album.listens.isEmpty()) Res.string.album_not_logged else Res.string.album_logged),
                    Modifier.background(colors.surfaceContainer, CircleShape).border(1.dp, colors.outlineVariant, CircleShape)
                        .padding(horizontal = 8.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall)
                album.rating?.let { score ->
                    Row(Modifier.background(colors.surfaceContainerLow, CircleShape).padding(horizontal = 8.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        CollectionScore(score, showScale = !compact)
                    }
                }
                if (album.favorite) StitchIcon(Glyph.Heart, Modifier.size(16.dp), colors.tertiary)
            }
            if (!compact) {
                credits()
                Spacer(Modifier.height(8.dp))
                AlbumMetrics(album, count, false)
            }
        }
    }
    if (compact) AlbumMetrics(album, count, true)
}

@Composable
private fun AlbumMetrics(album: MusicAlbum, count: Int, compact: Boolean) {
    val colors = MaterialTheme.colorScheme
    val metrics = listOf(
        Triple(Glyph.Music, Res.string.album_board_listens, stringResource(Res.string.album_board_plays, album.listens.size)),
        // The local catalog has no authoritative duration. Never estimate it from listen counts.
        Triple(Glyph.Clock, Res.string.album_board_duration, "—"),
        Triple(Glyph.Calendar, Res.string.album_board_recent, album.listens.maxOfOrNull { it.date }?.toString() ?: "—"),
        Triple(Glyph.Library, Res.string.album_board_versions, stringResource(Res.string.album_board_count, count)),
    )
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = when {
            maxWidth < 260.dp * layoutFontScale -> 1
            compact || maxWidth < 530.dp * layoutFontScale -> 2
            else -> 4
        }
        val gap = if (compact) 8.dp else 12.dp
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            metrics.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    row.forEach { (icon, label, value) ->
                        Column(Modifier.weight(1f).fillMaxHeight().background(colors.surfaceContainerLow, PanelShape)
                            .border(1.dp, colors.outlineVariant, PanelShape).padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 4.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (!compact) StitchIcon(icon, Modifier.size(16.dp), colors.onSurfaceVariant)
                                Text(stringResource(label), color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                            }
                            Text(value, Modifier.padding(top = if (!compact && icon == Glyph.Calendar) 6.dp else 0.dp),
                                style = if (icon == Glyph.Calendar) MaterialTheme.typography.labelMedium
                                else if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineMedium,
                                fontFamily = if (icon == Glyph.Calendar) FontFamily.Monospace else null)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AlbumTabs(page: Int, compact: Boolean, select: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val tabs = listOf(Triple("albumTracksTab", Glyph.List, Res.string.album_board_tracks),
        Triple("albumCreditsTab", Glyph.Info, if (compact) Res.string.album_board_credits else Res.string.album_desktop_credits),
        Triple("albumProfileTab", Glyph.Library, Res.string.album_board_profile))
    if (!compact) {
        DesktopDetailTabs(tabs.map { (tag, icon, label) -> DetailTab(stringResource(label), icon, tag) }, page, select)
        return
    }
    Column {
        Row(Modifier.selectableGroup().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            tabs.forEachIndexed { index, (tag, _, label) ->
                val selected = index == page
                Column(Modifier.testTag(tag).selectable(selected, role = Role.Tab) { select(index) }.drawBehind {
                    if (selected) {
                        val stroke = 2.dp.toPx()
                        drawRect(colors.primary, androidx.compose.ui.geometry.Offset(0f, size.height - stroke),
                            androidx.compose.ui.geometry.Size(size.width, stroke))
                    }
                }) {
                    Row(Modifier.heightIn(min = 44.dp)
                        .padding(start = 8.dp, end = 8.dp, top = 10.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(label), style = MaterialTheme.typography.labelMedium,
                            color = if (selected) colors.onSurface else colors.onSurfaceVariant)
                    }
                }
            }
        }
        HorizontalDivider()
    }
}

@Composable
private fun AlbumEditions(group: MusicGroup, editions: List<MusicGroup>, open: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val compact = LocalShellCompact.current
    Column(Modifier.fillMaxWidth().border(1.dp, colors.outlineVariant, PanelShape).clip(PanelShape).selectableGroup()) {
        editions.forEachIndexed { index, row ->
            if (index != 0) HorizontalDivider()
            val album = requireNotNull(row.album)
            val selected = row.id == group.id
            Row(Modifier.fillMaxWidth().testTag("albumEdition-" + row.id)
                .selectable(selected, role = Role.RadioButton) { if (!selected) open(row.id) }
                .padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp)) {
                Box(Modifier.size(if (compact) 36.dp else 40.dp).background(colors.surfaceContainerLow, PanelShape),
                    contentAlignment = Alignment.Center) {
                    StitchIcon(Glyph.Music, Modifier.size(if (compact) 18.dp else 20.dp), colors.onSurfaceVariant)
                }
                Column(Modifier.weight(1f)) {
                    Text(album.edition.ifBlank { stringResource(Res.string.album_board_edition, (index + 1).toString()) },
                        style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(Res.string.music_collection_counts, row.songs.size, row.listens),
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                if (selected) BoardLabel(stringResource(Res.string.album_board_current))
                else StitchIcon(Glyph.ChevronRight, Modifier.size(16.dp))
            }
        }
    }
}
