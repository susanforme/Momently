package app.momently

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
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
    val shape = MaterialTheme.shapes.large
    val fill = if (desktop && session.visible) colors.surfaceContainerLowest else colors.surfaceContainerLow
    val height = if (desktop) WindowSearchHeight else 40.dp
    Row(modifier.heightIn(min = height).background(fill, shape)
        .then(if (session.focused) Modifier.border(1.dp, if (desktop) colors.outlineVariant else colors.primary, shape) else Modifier)
        .pointerInput(session) { detectTapGestures { session.show() } }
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
            textStyle = (if (desktop) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium).copy(color = colors.onSurface),
            cursorBrush = SolidColor(colors.primary),
            decorator = { field ->
                Box(Modifier.heightIn(min = height), contentAlignment = Alignment.CenterStart) {
                    if (text.isEmpty()) Text(stringResource(if (desktop) Res.string.window_search else Res.string.discover_hint),
                        maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant)
                    field()
                }
            })
        if (desktop && (!session.visible || text.isEmpty())) SearchShortcut(mac)
        if (session.visible && text.isNotEmpty()) {
            val clear = stringResource(Res.string.shell_clear)
            IconButton({
                query.clearText()
                session.focus.requestFocus()
            }, Modifier.size(height).testTag("clearQuery").semantics { contentDescription = clear }) {
                StitchIcon(Glyph.Close, Modifier.size(16.dp), colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun SearchAction(icon: Glyph, label: String, tag: String, onClick: () -> Unit) {
    IconButton(onClick, Modifier.size(if (LocalShellCompact.current) 48.dp else 32.dp)
        .testTag(tag).semantics { contentDescription = label }) {
        StitchIcon(icon, Modifier.size(18.dp), MaterialTheme.colorScheme.onSurfaceVariant)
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
    var expanded by remember(session, term.isEmpty()) { mutableStateOf(false) }
    val showFilters = term.isEmpty() || filter.active || expanded
    Column(Modifier.fillMaxWidth().imePadding()) {
        if (compact) {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                ShellButton(Glyph.Back, stringResource(Res.string.shell_back), "shellBack", session::close)
                GlobalSearchInput(session, Modifier.weight(1f), desktop = false)
            }
        }
        Row(Modifier.fillMaxWidth().background(if (compact) colors.surfaceContainerLowest else colors.surfaceContainerLow)
            .padding(start = if (compact) 16.dp else 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(if (compact) Res.string.index_results else Res.string.index_label), Modifier.weight(1f),
                style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            count?.let { (size, more) ->
                val duration = if (compact) null else elapsed?.let { stringResource(Res.string.index_elapsed, it.toInt()) }
                val countText = when {
                    more -> Res.string.search_showing
                    compact -> Res.string.index_count_compact
                    else -> Res.string.shell_results
                }
                Text(listOfNotNull(stringResource(countText, size),
                    duration).joinToString(" · "), Modifier.testTag("searchCount").semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace, color = colors.onSurfaceVariant)
            }
            if (term.isNotEmpty() && !filter.active) {
                SearchAction(Glyph.Filter, stringResource(Res.string.query_filters), "showSearchFilters") {
                    expanded = !expanded
                }
            }
            SearchHistoryButtons(history, input) { query.setTextAndPlaceCursorAtEnd(it) }
            if (!compact) SearchAction(Glyph.Close, stringResource(Res.string.shell_back), "shellBack", session::close)
        }
        Column(Modifier.padding(horizontal = gutter)) {
            history.feedback?.let { SearchHistoryNotice(it) }
            if (showFilters) SearchFilterBar(filter, library.searchTags) { session.filter = it }
        }
        HorizontalDivider()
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
        val cards = !picker && LocalShellCompact.current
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
                contentPadding = if (cards) PaddingValues(horizontal = 16.dp, vertical = 12.dp) else PaddingValues(0.dp),
                verticalArrangement = Arrangement.spacedBy(if (cards) 8.dp else 0.dp),
            ) {
                items(visible, key = { "${it.kind}-${it.id}" }) { hit ->
                    val highlighted = !picker && visible.getOrNull(selected) == hit
                    MediaResult(hit, (if (picker) "logTitle-" else "hit-") + hit.id, open, highlighted, cards)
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
    id.startsWith("album:") -> stringResource(Res.string.index_music_album)
    else -> stringResource(Res.string.server_track)
}

@Composable
internal fun MediaResult(hit: MediaHit, tag: String, open: (MediaHit) -> Unit, highlighted: Boolean = false, card: Boolean = false) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val compact = LocalShellCompact.current
    val ref = MediaRef(hit.kind, hit.id)
    val category = ref.resultLabel()
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.large
    Row(
        Modifier.fillMaxWidth().testTag(tag)
            .then(if (card) Modifier.clip(shape).border(1.dp, colors.outlineVariant, shape) else Modifier)
            .then(if (highlighted) Modifier.background(MaterialTheme.colorScheme.surfaceContainerLow)
                .semantics { selected = true } else Modifier)
            .clickable(role = Role.Button) { open(hit) }
            .padding(horizontal = if (card) 8.dp else 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 8.dp),
    ) {
        val width = when {
            hit.kind == MediaKind.MUSIC -> if (compact) 48.dp else 40.dp
            compact -> 44.dp
            else -> 36.dp
        }
        val artworkHeight = if (hit.kind == MediaKind.MUSIC) width else if (compact) 64.dp else 48.dp
        MediaArtwork(
            hit.artworkRef ?: ref, hit.title,
            Modifier.size(width, artworkHeight).clip(MaterialTheme.shapes.small),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                Text(hit.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row(Modifier.background(if (highlighted) colors.surfaceContainer else colors.surfaceContainerLow,
                    MaterialTheme.shapes.small).padding(horizontal = 6.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    StitchIcon(hit.kind.icon, Modifier.size(12.dp))
                    Text(category, style = MaterialTheme.typography.labelSmall)
                }
            }
            val play = hit.play
            val platforms = play?.platforms.orEmpty().map(::archivePlatformName).distinctBy { it.lowercase() }
            val summary = card && play != null
            // Keep editions distinguishable, even when the totals belong to the same work.
            val detail = listOfNotNull(
                play?.let { mediaDuration(it.minutes, DurationStyle.Compact) },
                hit.releaseYear?.takeUnless { summary }?.toString(),
                hit.subtitle.takeIf { it.isNotBlank() }?.let { subtitle ->
                    val first = subtitle.substringBefore(" · ")
                    if (platforms.singleOrNull() == archivePlatformName(first))
                        subtitle.substringAfter(" · ", "").takeIf(String::isNotBlank)
                    else subtitle
                },
                hit.watchedEpisodes?.let { stringResource(Res.string.discover_episodes, it.toString()) },
                hit.lastActivity?.takeUnless { summary }?.let { CollectionDate(it) },
                hit.rating?.takeIf { card && !summary }?.let { personalRatingScale.label(it) },
            )
            if (detail.isNotEmpty() || platforms.isNotEmpty()) Row(
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (platforms.isNotEmpty()) Row(
                    Modifier.semantics { contentDescription = platforms.joinToString(", ") }.testTag("searchPlatforms-" + hit.id),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    for (name in platforms.take(3)) ArchivePlatformLogo(name, Modifier.size(14.dp))
                    if (platforms.size > 3) Text("+${platforms.size - 3}", style = MaterialTheme.typography.labelSmall)
                }
                Text(detail.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                    color = muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        when {
            card -> StitchIcon(Glyph.ChevronRight, Modifier.size(18.dp), muted)
            highlighted && !compact -> Text(stringResource(Res.string.index_enter), style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace, color = muted)
            else -> {
                if (hit.favorite) {
                    val favoriteLabel = stringResource(Res.string.favorite_label)
                    StitchIcon(Glyph.Heart, Modifier.size(16.dp).semantics { contentDescription = favoriteLabel })
                }
                hit.rating?.let { rating ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        CollectionScore(rating)
                    }
                }
            }
        }
    }
    if (!card) HorizontalDivider()
}
