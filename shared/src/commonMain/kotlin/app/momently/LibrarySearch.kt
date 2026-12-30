package app.momently

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import org.jetbrains.compose.resources.stringResource
import kotlin.time.TimeSource

internal class OpenEntry(val id: String, val consumed: () -> Unit)

@Composable
internal fun MediaKind.label() = stringResource(
    when (this) {
        MediaKind.MOVIE -> Res.string.category_movie
        MediaKind.GAME -> Res.string.category_game
        MediaKind.SERIES -> Res.string.category_series
        MediaKind.MUSIC -> Res.string.category_music
    },
)

@Composable
internal fun SectionTitle(title: String, dismiss: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        ShellButton(Glyph.Back, stringResource(Res.string.shell_back), "shellBack", dismiss)
        Text(title, Modifier.semantics { heading() },
            style = if (LocalShellCompact.current) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge)
    }
}

@Composable
internal fun GlobalSearchInput(session: LibrarySearchSession, modifier: Modifier, desktop: Boolean, mac: Boolean = false) = key(session) {
    val label = stringResource(Res.string.library_search)
    val query = session.query
    val text = query.text.toString()
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.medium
    Row(modifier.heightIn(min = 40.dp).background(colors.surfaceContainerLow, shape)
        .then(if (session.focused) Modifier.border(1.dp, colors.outline, shape) else Modifier)
        .padding(start = 12.dp, end = if (session.visible) 0.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        StitchIcon(Glyph.Search, Modifier.size(18.dp), colors.onSurfaceVariant)
        BasicTextField(query, Modifier.weight(1f).focusRequester(session.focus).onFocusChanged {
            session.focused = it.isFocused
            if (it.isFocused && !session.visible) session.show()
        }.testTag(if (session.visible) "libraryQuery" else "librarySearchInput").semantics { contentDescription = label },
            lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            onKeyboardAction = { performDefault -> session.history.confirm(text); performDefault() },
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
            cursorBrush = SolidColor(colors.primary),
            decorator = { field ->
                Box(Modifier.heightIn(min = 40.dp), contentAlignment = Alignment.CenterStart) {
                    if (text.isEmpty()) Text(stringResource(if (desktop) Res.string.window_search else Res.string.discover_hint),
                        maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant)
                    field()
                }
            })
        if (!session.visible && desktop) Text(if (mac) "⌘K" else "Ctrl K", style = MaterialTheme.typography.labelMedium)
        if (session.visible && text.isNotEmpty()) ShellButton(Glyph.Close, stringResource(Res.string.shell_clear), "clearQuery") {
            query.clearText()
            session.focus.requestFocus()
        }
    }
}

@Composable
internal fun LibrarySearch(library: MediaLibrary, session: LibrarySearchSession) {
    val query = session.query
    val input = query.text.toString()
    val filter = session.filter
    val compact = LocalShellCompact.current
    val gutter = if (compact) 12.dp else 16.dp
    val history = session.history
    val colors = MaterialTheme.colorScheme
    var elapsed by remember(input.trim(), filter) { mutableStateOf<Long?>(null) }
    var count by remember(input.trim(), filter) { mutableStateOf<Pair<Int, Boolean>?>(null) }
    val term = input.trim()
    val scope = term to filter
    if (session.displayed != scope) {
        session.displayed = scope
        session.selected = if (compact) -1 else 0
        session.list = androidx.compose.foundation.lazy.LazyListState()
        session.limit = SEARCH_BATCH
        session.matches = emptyList()
    }
    Column(Modifier.fillMaxWidth().imePadding()) {
        Column(Modifier.padding(horizontal = gutter)) {
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                ShellButton(Glyph.Back, stringResource(Res.string.shell_back), "shellBack", session::close)
                if (compact) GlobalSearchInput(session, Modifier.weight(1f), desktop = false)
                else {
                    Text(stringResource(Res.string.index_label), style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.weight(1f))
                    if (filter.active) TextButton({ session.filter = SearchFilter() }, Modifier.testTag("resetSearchFilters")) {
                        Text(stringResource(Res.string.shell_reset))
                    }
                }
                SearchHistoryButtons(history, input) { query.setTextAndPlaceCursorAtEnd(it) }
            }
            history.feedback?.let { SearchHistoryNotice(it) }
            SearchFilterBar(filter, library.searchTags) { session.filter = it }
        }
        HorizontalDivider()
        count?.let { (size, more) ->
            Row(Modifier.fillMaxWidth().background(colors.surfaceContainerLow).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(Res.string.index_results), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                val duration = if (compact) null else elapsed?.let { stringResource(Res.string.index_elapsed, it.toInt()) }
                Text(listOfNotNull(stringResource(if (more) Res.string.search_showing else Res.string.shell_results, size),
                    duration).joinToString(" · "), Modifier.testTag("searchCount").semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace, color = colors.onSurfaceVariant)
            }
        }
        if (term.isEmpty() && !filter.active) {
            Text(stringResource(Res.string.query_start), Modifier.padding(gutter), color = colors.onSurfaceVariant)
        } else {
            val allKinds = filter.copy(kinds = emptySet())
            var complete by remember(library, term, allKinds) { mutableStateOf(false) }
            val criteria = if (complete) allKinds else filter
            Box(Modifier.weight(1f, fill = false)) {
                key(library, term, criteria) {
                    SearchResults(library, term, criteria, filter.kinds, session::choose,
                        { size, more, ms -> count = size to more; elapsed = ms }, session = session) { complete = it }
                }
            }
        }
        if (!compact) {
            FlowRow(Modifier.fillMaxWidth().background(colors.surfaceContainerLow).padding(12.dp).testTag("indexShortcuts"),
                horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(Res.string.index_shortcuts), style = MaterialTheme.typography.labelSmall)
                if (LocalShelfSession.current?.focus != null) Text(stringResource(Res.string.index_filter),
                    style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            }
        }
    }
}

private const val SEARCH_BATCH = 50

@Composable
internal fun SearchResults(
    library: MediaLibrary,
    term: String,
    criteria: SearchFilter,
    kinds: Set<MediaKind>,
    open: (MediaHit) -> Unit,
    onCount: (Int, Boolean, Long) -> Unit = { _, _, _ -> },
    picker: Boolean = false,
    session: LibrarySearchSession? = null,
    onCompleteFirstPage: (Boolean) -> Unit = {},
) {
    var limit by remember { mutableIntStateOf(session?.limit ?: SEARCH_BATCH) }
    val scroll = session?.list ?: androidx.compose.foundation.lazy.rememberLazyListState()
    var attempt by remember { mutableIntStateOf(0) }
    var page by remember { mutableStateOf<SearchPage?>(null) }
    var latency by remember { mutableLongStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(limit, attempt) {
        failed = false
        loading = true
        try {
            if (term.isNotEmpty() && page == null && attempt == 0) delay(150)
            val start = TimeSource.Monotonic.markNow()
            val prefix = page?.hits.orEmpty().take(limit - SEARCH_BATCH)
            val cursor = prefix.lastOrNull()
            val results = if (cursor == null) library.searchPage(term, criteria, limit)
                else library.searchAfter(term, criteria, SEARCH_BATCH, cursor)
            var firstBatch = true
            results.collect { batch ->
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                // On invalidation a formerly loaded row may have moved, changed or been removed.
                val value = when {
                    cursor == null -> batch
                    !firstBatch -> library.searchPage(term, criteria, limit).first()
                    else -> SearchPage((prefix + batch.hits).distinctBy { it.kind to it.id }, batch.hasMore)
                }
                if (firstBatch) latency = start.elapsedNow().inWholeMilliseconds
                firstBatch = false
                if (criteria.kinds.isEmpty()) onCompleteFirstPage(limit == SEARCH_BATCH && !value.hasMore)
                page = value
                loading = false
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
            loading = false
        }
    }

    val colors = MaterialTheme.colorScheme
    Column(Modifier.widthIn(max = 896.dp).fillMaxWidth()) {
        if (failed) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(Res.string.search_page_error), Modifier.weight(1f), color = colors.error)
                TextButton({ attempt++ }, Modifier.testTag("searchRetry")) { Text(stringResource(Res.string.load_again)) }
            }
        }
        if (loading) BusyBar(Modifier.fillMaxWidth())
        val current = page ?: return@Column
        val visible = remember(current, kinds) {
            if (kinds.isEmpty() || criteria.kinds.isNotEmpty()) current.hits else current.hits.filter { it.kind in kinds }
        }
        SideEffect {
            if (session != null && session.selected > visible.lastIndex) session.selected = visible.lastIndex
            session?.matches = visible
            session?.limit = limit
            onCount(visible.size, current.hasMore, latency)
        }
        val selected = session?.selected ?: -1
        LaunchedEffect(selected, visible) {
            if (selected in visible.indices && scroll.layoutInfo.visibleItemsInfo.none { it.index == selected }) {
                scroll.scrollToItem(selected)
            }
        }
        if (visible.isEmpty()) Text(stringResource(
            if (picker && term.isEmpty()) Res.string.log_empty else Res.string.shelf_no_results,
        ), Modifier.padding(16.dp), color = colors.onSurfaceVariant)
        else key(kinds) {
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f, fill = false).testTag("searchResults"),
                state = scroll,
            ) {
                items(visible, key = { "${it.kind}-${it.id}" }) { hit ->
                    val highlighted = !picker && visible.getOrNull(selected) == hit
                    MediaResult(hit, (if (picker) "logTitle-" else "hit-") + hit.id, open, highlighted)
                }
                if (current.hasMore) item(key = "searchLoadMore") {
                    TextButton(
                        { limit = (limit.toLong() + SEARCH_BATCH).coerceAtMost(Int.MAX_VALUE.toLong()).toInt() },
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("searchLoadMore"),
                        enabled = !loading && !failed,
                    ) { Text(stringResource(Res.string.search_more)) }
                }
            }
        }
    }
}

@Composable
internal fun MediaRef.resultLabel(): String = when {
    kind != MediaKind.MUSIC -> kind.label()
    id.startsWith("artist:") -> stringResource(Res.string.music_artist)
    id.startsWith("album:") -> stringResource(Res.string.duplicate_album)
    else -> stringResource(Res.string.server_track)
}

@Composable
internal fun MediaResult(hit: MediaHit, tag: String, open: (MediaHit) -> Unit, highlighted: Boolean = false) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val compact = LocalShellCompact.current
    val ref = MediaRef(hit.kind, hit.id)
    val category = ref.resultLabel()
    Row(
        Modifier.fillMaxWidth().testTag(tag)
            .then(if (highlighted) Modifier.background(MaterialTheme.colorScheme.surfaceContainerLow)
                .semantics { selected = true } else Modifier)
            .clickable(role = Role.Button) { open(hit) }
            .padding(horizontal = 16.dp, vertical = if (compact) 12.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp),
    ) {
        val width = if (compact) 44.dp else 36.dp
        val artworkHeight = if (hit.kind == MediaKind.MUSIC) width else if (compact) 64.dp else 48.dp
        MediaArtwork(
            ref, hit.title,
            Modifier.size(width, artworkHeight).clip(MaterialTheme.shapes.small),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(hit.title, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (!compact) Text(category,
                    Modifier.background(MaterialTheme.colorScheme.surfaceContainerLow, MaterialTheme.shapes.small)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    style = MaterialTheme.typography.labelSmall, color = muted)
            }
            val detail = listOfNotNull(
                category.takeIf { compact },
                hit.releaseYear?.toString(), hit.subtitle.takeIf { it.isNotBlank() },
                hit.watchedEpisodes?.let { stringResource(Res.string.discover_episodes, it.toString()) },
                hit.lastActivity?.let { CollectionDate(it) },
            )
            if (detail.isNotEmpty()) Text(detail.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                color = muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (hit.favorite) {
            val favoriteLabel = stringResource(Res.string.favorite_label)
            StitchIcon(Glyph.Heart, Modifier.size(16.dp).semantics { contentDescription = favoriteLabel })
        }
        hit.rating?.let { rating ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                CollectionScore(rating)
            }
        }
        if (compact) StitchIcon(Glyph.ChevronRight, Modifier.size(18.dp), muted)
        else if (highlighted && hit.rating == null) Text(stringResource(Res.string.index_enter),
            style = MaterialTheme.typography.labelSmall, color = muted)
    }
    HorizontalDivider()
}
