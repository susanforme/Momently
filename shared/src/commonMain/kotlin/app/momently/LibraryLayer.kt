package app.momently

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import app.momently.media.*
import app.momently.resources.*
import org.jetbrains.compose.resources.stringResource

private object SearchBack : NavigationEventInfo()
internal val LocalLibrarySearch = compositionLocalOf<LibrarySearchSession?> { null }
internal val LocalSearchPreview = compositionLocalOf { false }

/** One per open library. Queries, drafts and results are deliberately not persisted. */
internal class LibrarySearchSession(val history: SearchHistoryActions) {
    val query = TextFieldState()
    val focus = FocusRequester()
    val origin = FocusRequester()
    var visible by mutableStateOf(false)
    var hit by mutableStateOf<MediaHit?>(null)
    var filter by mutableStateOf(SearchFilter())
    var focused by mutableStateOf(false)
    var selected by mutableIntStateOf(-1)
    var matches: List<MediaHit> = emptyList()
    private var revision = 0L
    var displayed: Pair<String, SearchFilter>? = null
    var returnTarget: ShelfSearchFocus? = null
    var restore by mutableStateOf(false)
    var limit by mutableIntStateOf(50)
    var list = LazyListState()

    fun show() {
        if (visible) { focus.requestFocus(); return }
        if (hit == null) origin.saveFocusedChild()
        revision++
        hit = null
        visible = true
    }
    fun close() {
        if (visible || hit != null) restore = true
        visible = false
        hit = null
    }
    fun preview(item: MediaHit) {
        if (!visible) origin.saveFocusedChild()
        visible = false
        hit = item
    }
    fun choose(item: MediaHit) {
        val text = query.text.toString().trim()
        val criteria = filter
        val selection = ++revision
        history.confirm(text) {
            if (visible && revision == selection && filter == criteria && text == query.text.toString().trim()) {
                preview(item)
            }
        }
    }
    fun handle(event: KeyEvent): Boolean {
        if (query.composition != null) return false
        if (event.key == Key.Escape) { close(); return true }
        if (!focused || displayed != (query.text.toString().trim() to filter) || matches.isEmpty()) return false
        when (event.key) {
            Key.DirectionDown -> selected = (selected + 1).coerceAtMost(matches.lastIndex)
            Key.DirectionUp -> selected = if (selected < 0) matches.lastIndex else (selected - 1).coerceAtLeast(0)
            Key.Enter, Key.NumPadEnter -> matches.getOrNull(selected.coerceAtLeast(0))?.let(::choose)
            else -> return false
        }
        return true
    }
}

@Composable
internal fun CompactDetailSearch() {
    val session = LocalLibrarySearch.current ?: return
    if (LocalShellCompact.current && LocalDesktopWindow.current == null && !LocalSearchPreview.current) {
        ShellButton(Glyph.Search, stringResource(Res.string.library_search), "detailSearch", session::show)
    }
}

@Composable
internal fun BoxScope.SearchLayer(library: MediaLibrary, session: LibrarySearchSession, windowWidth: Dp) {
    val compact = LocalShellCompact.current
    val manager = LocalFocusManager.current
    if (session.restore) LaunchedEffect(session) {
        manager.clearFocus()
        withFrameNanos { }
        if (!session.visible && session.hit == null) {
            session.returnTarget?.requestFocus() ?: session.origin.restoreFocusedChild()
        }
        session.returnTarget = null
        session.restore = false
    }
    val hit = session.hit
    if (hit != null) key(hit.kind, hit.id) { ResultShelf(library, hit, session::close) }
    if (!session.visible) return
    if (LocalNavigationEventDispatcherOwner.current != null) {
        NavigationBackHandler(rememberNavigationEventState(SearchBack), onBackCompleted = session::close)
    }
    val label = stringResource(Res.string.library_search)
    if (!compact) Box(Modifier.matchParentSize().clickable(interactionSource = null, indication = null,
        onClick = session::close).clearAndSetSemantics {})
    // The window field already has 8 dp below it. Anchor the results at the divider.
    val frame = if (compact) Modifier.fillMaxSize()
        else Modifier.align(Alignment.TopCenter)
            .width(windowSearchWidth(windowWidth, LocalDesktopWindow.current?.platform == DesktopPlatform.Mac, expanded = true))
            .heightIn(max = 580.dp)
    Surface(frame.testTag("searchLayer").semantics { paneTitle = label },
        shape = if (compact) androidx.compose.ui.graphics.RectangleShape else MaterialTheme.shapes.extraLarge,
        color = if (compact) pageColor() else MaterialTheme.colorScheme.surfaceContainerLowest, shadowElevation = if (compact) 0.dp else 6.dp,
        border = if (compact) null else androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        LibrarySearch(library, session)
    }
    LaunchedEffect(session, compact) {
        withFrameNanos { }
        if (session.visible) session.focus.requestFocus()
    }
}

// The real collection stays composed underneath. A separate shelf session never resets its filters or scroll.
@Composable
private fun ResultShelf(library: MediaLibrary, hit: MediaHit, dismiss: () -> Unit) {
    val overlay = remember { ShelfOverlay() }
    var opened by remember { mutableStateOf(false) }
    var consumed by remember { mutableStateOf(false) }
    val request = if (consumed) null else remember(hit.id) { OpenEntry(hit.id) { consumed = true } }
    LaunchedEffect(overlay.close) {
        if (overlay.close != null) opened = true else if (opened) dismiss()
    }
    CompositionLocalProvider(
        LocalSearchPreview provides true, LocalShelfOverlay provides overlay,
        LocalShelfSession provides remember { ShelfSession() }, LocalOrganize provides null,
        LocalOpenReview provides null,
    ) {
        Box(Modifier.fillMaxSize().testTag("resultShelf")) {
            when (hit.kind) {
                MediaKind.MOVIE -> RecordFeed(library.movies.entries) { MovieShelf(library.movies, it, request) }
                MediaKind.SERIES -> SeriesShelf(library.series, request)
                MediaKind.GAME -> GameShelf(library.games, library.management, request)
                MediaKind.MUSIC -> MusicShelf(library.music, request)
            }
            if (!opened && overlay.close == null) {
                Surface(Modifier.fillMaxSize()) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        if (consumed) Text(stringResource(Res.string.log_missing)) else BusySpinner(Modifier.size(28.dp))
                        ShellButton(Glyph.Back, stringResource(Res.string.shell_back), "cancelResult", dismiss)
                    }
                }
            }
        }
    }
}
