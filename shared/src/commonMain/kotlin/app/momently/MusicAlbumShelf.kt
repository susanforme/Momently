package app.momently

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.momently.media.MediaKind
import app.momently.media.Song
import app.momently.resources.*
import org.jetbrains.compose.resources.stringResource

// Match all facets on one recording or on the independent album, never across records.
internal fun MusicGroup.matchesTracks(query: String, predicates: List<(Song) -> Boolean>): Boolean {
    val matchGroup = title.contains(query, true) || artist?.contains(query, true) == true ||
        album?.edition?.contains(query, true) == true || album?.review?.contains(query, true) == true
    if (predicates.isEmpty() && matchGroup) return true
    return songs.any { song ->
        predicates.all { it(song) } && (matchGroup || song.details.title.contains(query, true) ||
            song.details.artist.contains(query, true) || song.details.genre.contains(query, true) ||
            song.details.collaborators.any { it.contains(query, true) })
    }
}

private fun MusicGroup.posterCaption(): ShelfCaption {
    val caption = albumCaption()
    // Only move a year-only edition beside the title. A listen date is not a release date.
    val year = album?.edition?.takeIf { it.length == 4 }?.toIntOrNull()
        ?.takeIf { it in 1000..9999 }
    return ShelfCaption(artist.orEmpty(), caption.rating, caption.favorite, caption.date,
        year = year, useArtwork = caption.useArtwork)
}

@Composable
internal fun MusicAlbumShelf(
    groups: List<MusicGroup>,
    browsing: ShelfBrowsing,
    focus: FocusRequester,
    returning: ShelfReturnFocus,
    tabs: @Composable () -> Unit,
    selected: String?,
    open: (String) -> Unit,
    add: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val compact = LocalShellCompact.current
    val gutter = if (compact) 16.dp else 24.dp
    val label = stringResource(Res.string.stitch_album_add)
    val query = browsing.field.text.toString().trim()
    val filters = listOf(
        ShelfFilter<Song>(stringResource(Res.string.stitch_album_listened)) { it.listens.isNotEmpty() },
        ShelfFilter<Song>(stringResource(Res.string.filter_favorites), ShelfFacet.Favorite) { it.details.favorite },
        ShelfFilter<Song>(stringResource(Res.string.stitch_album_rated), ShelfFacet.Rating) { it.details.rating != null },
    )
    val order = browsing.order
    val chosen = browsing.selected
    val visible = remember(groups, query, chosen, order) {
        val predicates = chosen.map { filters[it - 1].accepts }
        val matches = groups.filter { group ->
            val profile = group.album
            val own = profile != null && chosen.isNotEmpty() &&
                chosen.all { when (it) {
                    1 -> profile.listens.isNotEmpty()
                    2 -> profile.favorite
                    else -> profile.rating != null
                } } && group.matchesTracks(query, emptyList())
            own || group.matchesTracks(query, predicates)
        }
        when (order) {
            1 -> matches.sortedByDescending { it.latest }
            2 -> matches.sortedByDescending { it.listens + it.album?.listens.orEmpty().size }
            else -> matches
        }
    }
    var grid by rememberSaveable { mutableStateOf(true) }
    val state = rememberLazyGridState()
    if (selected == null) returning.Fallback(focus, groups.isNotEmpty()) { key -> visible.any { it.key == key } }
    // On a new album or a listen that changes the sort order, return to the same release.
    LaunchedEffect(selected, visible) {
        if (selected != null && state.layoutInfo.visibleItemsInfo.none { it.key == "album-$selected" }) {
            val index = visible.indexOfFirst { it.id == selected }
            if (index >= 0) state.requestScrollToItem(index)
        }
    }
    LaunchedEffect(query, chosen, order) {
        if (state.layoutInfo.totalItemsCount > 0 && selected == null) state.requestScrollToItem(0)
    }
    // The album board owns the workspace until Back returns to this grid.
    if (selected != null && groups.any { it.id == selected }) return
    BoxWithConstraints(Modifier.fillMaxSize().background(pageColor())) {
        val columns = when {
            !grid || compact && layoutFontScale > 1.5f && maxWidth < 400.dp -> 1
            compact || maxWidth < 448.dp -> 2
            maxWidth < 832.dp -> 3
            maxWidth < 1088.dp -> 4
            else -> 5
        }
        val title = MediaKind.MUSIC.label()
        // Reserve three 44 dp tabs plus the menu. Keep full-width controls for longer translations and larger fonts.
        val inlineTabs = compact && title.length <= 2 && maxWidth >= 390.dp && layoutFontScale <= 1f
        Column {
            Column(Modifier.fillMaxWidth().background(toolbarColor(compact)).heightIn(max = this@BoxWithConstraints.maxHeight * .58f).verticalScroll(rememberScrollState())
                .padding(start = gutter, end = gutter, top = if (compact) 6.dp else 16.dp,
                    bottom = if (compact && groups.isNotEmpty()) 4.dp else 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val header: (@Composable () -> Unit)? = when {
                    !compact -> tabs
                    inlineTabs -> {
                        {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
                                Box(Modifier.width(200.dp)) { tabs() }
                            }
                        }
                    }
                    else -> null
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    CollectionBar(title, compact, groups.isEmpty(), grid, { grid = it }, null,
                        label, "addEntry", add, gridLabel = stringResource(Res.string.stitch_album_wall),
                        titleContent = header)
                    if (compact) ShellCategories()
                }
                if (compact && !inlineTabs) tabs()
                if (groups.isNotEmpty()) {
                    CollectionSearch(
                        compact, browsing.field, focus,
                        stringResource(Res.string.stitch_album_search), "musicDirectorySearch",
                        filters,
                        (0..filters.size).map { "albumFilter$it" }, chosen, { browsing.toggle(it, filters) },
                        emptyList(), order, { browsing.order = it }, directFilters = compact,
                    )
                }
            }
            HorizontalDivider()
            if (visible.isEmpty()) {
                Column(Modifier.fillMaxWidth().weight(1f).readingSurface().verticalScroll(rememberScrollState()).padding(gutter),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
                    StitchIcon(if (groups.isEmpty()) Glyph.Music else Glyph.Search, Modifier.size(36.dp), colors.onSurfaceVariant)
                    Text(stringResource(if (groups.isEmpty()) Res.string.music_no_albums else Res.string.music_no_matches),
                        style = MaterialTheme.typography.bodyLarge)
                    if (groups.isEmpty()) CollectionAdd(label, "addEntry", add)
                    else StitchTextButton(browsing::reset) { Text(stringResource(Res.string.clear_filters)) }
                }
            } else {
                LazyVerticalGrid(
                    GridCells.Fixed(columns), Modifier.weight(1f).fillMaxWidth().testTag("albumCollection")
                        .then(if (grid && compact) Modifier.background(pageColor(colors.surface)) else Modifier),
                    state = state, contentPadding = PaddingValues(gutter),
                    horizontalArrangement = Arrangement.spacedBy(gutter),
                    verticalArrangement = posterSpacing(grid, compact, if (grid) gutter else 0.dp),
                ) {
                    items(visible, key = { it.key }) { group ->
                        Column {
                            ShelfTile(
                                group.coverRef, group.title,
                                if (grid) group.posterCaption() else group.albumCaption(), grid,
                                returning.item(group.key), tag = group.key,
                            ) { open(group.id) }
                            if (!grid) HorizontalDivider()
                        }
                    }
                }
            }
            if (compact && groups.isNotEmpty()) {
                HorizontalDivider()
                CollectionAdd(label, "addEntry", add, Modifier.fillMaxWidth().background(footerColor()).padding(horizontal = gutter, vertical = 8.dp))
            }
        }
    }
}
