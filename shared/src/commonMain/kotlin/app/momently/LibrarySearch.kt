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
import org.jetbrains.compose.resources.stringResource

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
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
internal fun LibrarySearch(
    library: MediaLibrary,
    query: TextFieldState,
    filter: SearchFilter,
    onFilterChange: (SearchFilter) -> Unit,
    focus: FocusRequester,
    dismiss: () -> Unit,
    open: (MediaHit) -> Unit,
) {
    val input = query.text.toString()
    val history = rememberSearchHistory(library.searchHistory)
    val compact = LocalShellCompact.current
    val gutter = if (compact) 16.dp else 24.dp
    val colors = MaterialTheme.colorScheme
    val label = stringResource(Res.string.library_search)
    Column(Modifier.fillMaxSize().imePadding()) {
        SectionTitle(if (compact) stringResource(Res.string.search_action) else label, dismiss, Modifier.padding(top = 6.dp))
        Column(Modifier.padding(horizontal = gutter)) {
            var focused by remember { mutableStateOf(false) }
            Row(
                Modifier.widthIn(max = 576.dp).fillMaxWidth().heightIn(min = 48.dp)
                    .background(colors.surfaceContainerLow, MaterialTheme.shapes.small)
                    .then(if (focused) Modifier.border(1.dp, colors.outline, MaterialTheme.shapes.small) else Modifier)
                    .padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StitchIcon(Glyph.Search, Modifier.size(18.dp), colors.onSurfaceVariant)
                BasicTextField(
                    query,
                    Modifier.weight(1f).focusRequester(focus).onFocusChanged { focused = it.isFocused }
                        .testTag("libraryQuery").semantics { contentDescription = label },
                    lineLimits = TextFieldLineLimits.SingleLine,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    onKeyboardAction = { performDefault ->
                        history.confirm(input)
                        performDefault()
                    },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
                    cursorBrush = SolidColor(colors.primary),
                    decorator = { field ->
                        Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
                            if (input.isEmpty()) Text(label, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                            field()
                        }
                    },
                )
                if (input.isNotEmpty()) {
                    ShellButton(Glyph.Close, stringResource(Res.string.shell_clear), "clearQuery") {
                        query.clearText()
                        focus.requestFocus()
                    }
                }
                SearchHistoryButtons(history, input) { query.setTextAndPlaceCursorAtEnd(it) }
            }
            history.feedback?.let { SearchHistoryNotice(it) }
            LaunchedEffect(focus) { focus.requestFocus() }
            SearchFilterBar(filter, library.searchTags, onFilterChange)
        }
        HorizontalDivider()
        val term = input.trim()
        if (term.isEmpty() && !filter.active) {
            Text(stringResource(Res.string.query_start), Modifier.padding(gutter), color = colors.onSurfaceVariant)
        } else {
            // Quick type switches can reuse a complete first page. Never filter a truncated page in memory.
            val allKinds = filter.copy(kinds = emptySet())
            var complete by remember(library, term, allKinds) { mutableStateOf(false) }
            val criteria = if (complete) allKinds else filter
            key(library, term, criteria) {
                SearchResults(library, term, criteria, filter.kinds, { hit ->
                    history.confirm(term) { open(hit) }
                }) { complete = it }
            }
        }
    }
}

private const val SEARCH_BATCH = 50

@Composable
private fun SearchResults(
    library: MediaLibrary,
    term: String,
    criteria: SearchFilter,
    kinds: Set<MediaKind>,
    open: (MediaHit) -> Unit,
    onCompleteFirstPage: (Boolean) -> Unit,
) {
    var limit by remember { mutableIntStateOf(SEARCH_BATCH) }
    var attempt by remember { mutableIntStateOf(0) }
    var page by remember { mutableStateOf<SearchPage?>(null) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(limit, attempt) {
        failed = false
        loading = true
        try {
            if (term.isNotEmpty() && page == null && attempt == 0) delay(150)
            library.searchPage(term, criteria, limit).collect { value ->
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

    val gutter = if (LocalShellCompact.current) 16.dp else 24.dp
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().padding(horizontal = gutter)) {
        if (failed) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(Res.string.search_page_error), Modifier.weight(1f), color = colors.error)
                TextButton({ attempt++ }, Modifier.testTag("searchRetry")) { Text(stringResource(Res.string.load_again)) }
            }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        val current = page ?: return@Column
        val visible = remember(current, kinds) {
            if (kinds.isEmpty() || criteria.kinds.isNotEmpty()) current.hits else current.hits.filter { it.kind in kinds }
        }
        Text(
            stringResource(if (current.hasMore) Res.string.search_showing else Res.string.shell_results, visible.size),
            Modifier.padding(vertical = 10.dp).testTag("searchCount").semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace,
            color = colors.onSurfaceVariant,
        )
        if (visible.isEmpty()) Text(stringResource(Res.string.shelf_no_results))
        else key(kinds) {
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f, fill = false).clip(MaterialTheme.shapes.small)
                    .border(1.dp, colors.outlineVariant, MaterialTheme.shapes.small).testTag("searchResults"),
            ) {
                items(visible, key = { "${it.kind}-${it.id}" }) { hit ->
                    MediaResult(hit, "hit-${hit.id}", open)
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
internal fun MediaResult(hit: MediaHit, tag: String, open: (MediaHit) -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.fillMaxWidth().testTag(tag).clickable(role = Role.Button) { open(hit) }.padding(12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val artworkHeight = if (hit.kind == MediaKind.MUSIC) 44.dp else 62.dp
        MediaArtwork(
            MediaRef(hit.kind, hit.id), hit.title,
            Modifier.size(44.dp, artworkHeight).clip(MaterialTheme.shapes.extraSmall),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(hit.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                listOf(hit.kind.label(), hit.subtitle).filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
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
        StitchIcon(Glyph.ChevronRight, Modifier.size(16.dp), muted)
    }
    HorizontalDivider()
}
