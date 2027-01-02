package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import app.momently.resources.*
import app.momently.media.MediaKind
import app.momently.media.MediaRef
import kotlinx.datetime.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun <T> RecordFeed(records: Flow<List<T>>, content: @Composable (List<T>) -> Unit) {
    var data by remember(records) { mutableStateOf<List<T>?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(records, attempt) {
        failed = false
        try {
            records.collect { data = it }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
    }
    Column(Modifier.fillMaxSize()) {
        if (failed) {
            Row(Modifier.padding(Gap), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(Res.string.shelf_load_error), Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                StitchTextButton({ attempt++ }) { Text(stringResource(Res.string.load_again)) }
            }
        }
        val current = data
        if (current != null) content(current)
        else if (!failed) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            BusySpinner()
        }
    }
}

private object EntryPage : NavigationEventInfo()

@Composable
internal fun <T : Any> RecordShelf(
    kind: MediaKind,
    request: OpenEntry?,
    records: Flow<List<T>>,
    id: (T) -> String,
    title: (T) -> String,
    activity: (T) -> LocalDate?,
    caption: @Composable (T, LocalDate?) -> ShelfCaption,
    filters: List<ShelfFilter<T>>,
    rating: (T) -> Int?,
    metricLabel: String,
    metric: (T) -> Long,
    matches: (T, String) -> Boolean,
    addLabel: String,
    onAdd: () -> Unit,
    addDialog: @Composable (List<T>, (String) -> Unit) -> Unit,
    tileTitle: @Composable (T) -> String = { title(it) },
    tabs: (@Composable () -> Unit)? = null,
    platformImport: GameImportAction? = null,
    fullDetails: (@Composable (T, List<T>, () -> Unit, (T) -> Unit) -> Unit)? = null,
    detailFooter: (@Composable (T) -> Unit)? = null,
    details: @Composable (T, List<T>, (T) -> Unit) -> Unit,
) {
    val browsing = rememberShelfBrowsing(kind.name)
    val field = browsing.field
    val filter = browsing.selected
    val order = browsing.order
    val query = field.text.toString()
    var grid by rememberSaveable { mutableStateOf(true) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val search = remember { FocusRequester() }
    val returning = remember { ShelfReturnFocus() }
    val compact = LocalShellCompact.current
    val gameHeader = compact && kind == MediaKind.GAME
    var expanded by remember(browsing) { mutableStateOf(query.isNotEmpty()) }
    var focusWhenShown by remember { mutableStateOf(false) }
    val searchVisible = !gameHeader || expanded || query.isNotEmpty()
    val openSearch: () -> Unit = {
        expanded = true
        focusWhenShown = true
    }
    val closeSearch = { field.clearText(); expanded = false; focusWhenShown = false }
    val colors = MaterialTheme.colorScheme
    val gutter = if (compact) 16.dp else 24.dp
    val close = { returning.returnTo(selectedId); selectedId = null }
    val reset = browsing::reset
    val state = rememberLazyGridState()
    LaunchedEffect(field) {
        snapshotFlow { field.text.toString() }.drop(1).collect { state.requestScrollToItem(0) }
    }
    RecordFeed(records) { entries ->
        // Creation checks the whole active collection, including items hidden by a filter.
        // Only a successful local creation may open a new detail. Sync, restore and trash
        // can also change the first row while the shelf is mounted or off screen.
        addDialog(entries) { created -> selectedId = created }
        // Cached localized names can change without changing any personal records.
        val sorted = remember(entries, order, if (order == 1) title else null) {
            when (order) {
                1 -> entries.map { it to title(it).lowercase() }.sortedBy { it.second }.map { it.first }
                2 -> entries.map { it to activity(it) }.sortedByDescending { it.second }.map { it.first }
                3, 4 -> entries.byRating(order == 3, rating)
                5 -> entries.map { it to metric(it) }.sortedByDescending { it.second }.map { it.first }
                else -> entries
            }
        }
        val filtered = remember(sorted, query, filter, if (query.isNotBlank()) matches else null) {
            val term = query.trim()
            val predicates = filter.map { filters[it - 1].accepts }
            sorted.filter { item -> predicates.all { it(item) } && (term.isEmpty() || matches(item, term)) }
        }
        LaunchedEffect(request?.id) {
            if (request != null) {
                reset()
                selectedId = request.id
                request.consumed()
            }
        }
        val selected = selectedId?.let { key -> entries.firstOrNull { id(it) == key } }
        val searchable = selected == null && entries.isNotEmpty()
        LaunchedEffect(focusWhenShown, searchable) {
            if (focusWhenShown) {
                if (searchable) search.requestFocus()
                focusWhenShown = false
            }
        }
        returning.Fallback(search, entries.isNotEmpty(), openSearch) { key -> filtered.any { id(it) == key } }
        ShelfSearchTarget(search, searchable, openSearch)
        LaunchedEffect(selectedId, filtered) {
            val key = selectedId ?: return@LaunchedEffect
            if (state.layoutInfo.visibleItemsInfo.none { it.key == key }) {
                val index = filtered.indexOfFirst { id(it) == key }
                if (index >= 0) state.requestScrollToItem(index)
            }
        }
        if (LocalNavigationEventDispatcherOwner.current != null) {
            NavigationBackHandler(rememberNavigationEventState(EntryPage), isBackEnabled = selected != null || gameHeader && searchVisible && searchable,
                onBackCompleted = if (selected != null) close else closeSearch)
        }
        BoxWithConstraints(
            Modifier.fillMaxSize().background(pageColor()).onPreviewKeyEvent { event ->
                when {
                    event.type != KeyEventType.KeyDown -> false
                    event.key == Key.Escape && selected != null -> {
                        returning.returnTo(selectedId, keyboard = true)
                        selectedId = null
                        true
                    }
                    searchable && gameHeader && searchVisible && event.key == Key.Escape -> { closeSearch(); true }
                    searchable && event.key == Key.F &&
                        (event.isCtrlPressed || event.isMetaPressed) -> { openSearch(); true }
                    else -> false
                }
            },
        ) {
            val behind = if (selected == null) Modifier else Modifier.clearAndSetSemantics {}.focusProperties { canFocus = false }
            val empty = entries.isEmpty()
            val floatingImport = compact && platformImport != null
            val importClearance = if (floatingImport) 32.dp + 48.dp * layoutFontScale.coerceAtLeast(1f) else gutter
            val columns = when {
                !grid -> 1
                compact && layoutFontScale > 1.5f && maxWidth < 400.dp -> 1
                compact -> if (maxWidth < 560.dp) 2 else 3
                maxWidth < 832.dp && kind != MediaKind.GAME -> 3
                maxWidth < 1088.dp -> 4
                else -> 5
            }
            // A full-page destination replaces its shelf. Keep scroll and filter state above
            // this branch but release off-screen artwork, title requests and focus targets.
            val toolbarScroll = rememberScrollState()
            if (selected == null || fullDetails == null) Column(Modifier.fillMaxSize().then(behind)) {
                Column(
                    Modifier.fillMaxWidth().background(toolbarColor(compact)).heightIn(max = this@BoxWithConstraints.maxHeight * .58f).verticalScroll(toolbarScroll)
                        .padding(start = gutter, end = gutter, top = if (compact) 6.dp else 16.dp,
                            bottom = if (!compact || empty) 16.dp else 4.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        CollectionBar(kind.label(), compact, empty, grid, { grid = it }, null, addLabel, "addEntry", onAdd,
                            platformImport = platformImport, gameSearch = openSearch.takeIf { gameHeader },
                            titleContent = if (!compact && kind == MediaKind.MUSIC) tabs else null)
                        if (compact) ShellCategories()
                    }
                    if (compact && platformImport?.hasSavedAccount == true) SavedStoreStrip(platformImport.launch)
                    if (compact || kind != MediaKind.MUSIC) tabs?.invoke()
                    if (!empty) {
                        val placeholder = when (kind) {
                            MediaKind.GAME -> Res.string.shelves_game_search
                            MediaKind.SERIES -> Res.string.shelves_series_search
                            MediaKind.MUSIC -> Res.string.shelves_music_search
                            else -> Res.string.shelf_search
                        }
                        CollectionSearch(
                            compact, field, search,
                            stringResource(placeholder), "entrySearch",
                            filters,
                            (0..filters.size).map { "entryFilter$it" }, filter, { browsing.toggle(it, filters); state.requestScrollToItem(0) },
                            listOf(Res.string.shelves_newest, Res.string.shelves_title, Res.string.shelves_recent,
                                Res.string.shelf_high_rating, Res.string.shelf_low_rating)
                                .map { stringResource(it) } + metricLabel,
                            order, { browsing.order = it; state.requestScrollToItem(0) },
                            directFilters = compact && !gameHeader, searchVisible = searchVisible,
                            sortInFilter = kind == MediaKind.SERIES,
                            quickFilterCount = if (kind == MediaKind.SERIES) 3 else filters.size,
                            closeSearch = closeSearch.takeIf { gameHeader },
                        )
                    }
                }
                HorizontalDivider()
                if (filtered.isEmpty()) {
                    Column(
                        Modifier.fillMaxWidth().weight(1f).readingSurface().verticalScroll(rememberScrollState())
                            .padding(start = gutter, top = gutter, end = gutter, bottom = importClearance),
                        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        val icon = when {
                            !empty -> Glyph.Search
                            kind == MediaKind.GAME -> Glyph.Game
                            kind == MediaKind.MUSIC -> Glyph.Music
                            else -> Glyph.Series
                        }
                        Box(Modifier.size(64.dp).background(colors.surfaceContainerLow, RoundedCornerShape(18.dp)),
                            contentAlignment = Alignment.Center) { StitchIcon(icon, Modifier.size(32.dp)) }
                        Text(stringResource(if (empty) Res.string.shelf_empty else Res.string.shelf_no_results),
                            style = MaterialTheme.typography.titleLarge)
                        if (empty) {
                            Text(stringResource(Res.string.shelf_empty_hint), color = colors.onSurfaceVariant)
                            CollectionAdd(addLabel, "addEntry", onAdd)
                        } else StitchTextButton(reset) { Text(stringResource(Res.string.clear_filters)) }
                    }
                } else {
                    LazyVerticalGrid(
                        GridCells.Fixed(columns), Modifier.weight(1f).fillMaxWidth().testTag("entryCollection"),
                        state = state, contentPadding = PaddingValues(gutter, gutter, gutter, importClearance),
                        horizontalArrangement = Arrangement.spacedBy(if (kind == MediaKind.GAME && compact) 12.dp
                            else if (kind == MediaKind.GAME || compact) 16.dp else 24.dp),
                        verticalArrangement = posterSpacing(grid, compact, if (!grid) 0.dp
                            else if (compact && kind != MediaKind.GAME) 16.dp else 24.dp),
                    ) {
                        items(filtered, key = id) { entry ->
                            val date = remember(entry) { activity(entry) }
                            Column {
                                ShelfTile(MediaRef(kind, id(entry)), tileTitle(entry), caption(entry, date), grid,
                                    returning.item(id(entry))) {
                                    selectedId = id(entry)
                                }
                                if (!grid) HorizontalDivider()
                            }
                        }
                    }
                }
                if (compact && !empty && !floatingImport) {
                    HorizontalDivider()
                    CollectionAdd(addLabel, "addEntry", onAdd, Modifier.fillMaxWidth().background(footerColor()).padding(horizontal = gutter, vertical = 8.dp))
                }
            }
            if (compact && platformImport != null && selected == null) {
                StitchButton(platformImport.launch, Modifier.align(Alignment.BottomEnd).padding(16.dp)
                    .heightIn(min = 48.dp).testTag("platformImport"),
                    shape = RoundedCornerShape(50), elevation = ButtonDefaults.elevatedButtonElevation(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
                    StitchIcon(Glyph.Plus, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(Res.string.store_entry), style = MaterialTheme.typography.labelMedium)
                }
            }
            if (selected != null) key(id(selected)) {
                if (fullDetails != null) {
                    fullDetails(selected, entries, close) { selectedId = id(it) }
                } else {
                    val name = title(selected)
                    val footerLimit = maxHeight * .33f
                    ShelfDrawer(
                        title = name,
                        label = stringResource(when (kind) {
                            MediaKind.SERIES -> Res.string.stitch_series_progress
                            MediaKind.GAME -> Res.string.stitch_game_details
                            else -> Res.string.music_songs
                        }),
                        close = close,
                    ) {
                        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                            .padding(horizontal = gutter, vertical = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            ShelfIdentity(MediaRef(kind, id(selected)), name, caption(selected, null))
                            if (filtered.none { id(it) == id(selected) }) {
                                Text(stringResource(Res.string.filtered_out))
                                StitchTextButton(reset) { Text(stringResource(Res.string.clear_filters)) }
                            }
                            details(selected, entries) { selectedId = id(it) }
                            if (kind == MediaKind.SERIES) TmdbRecord(MediaRef(kind, id(selected)))
                            HorizontalDivider()
                            EntryMetadata(kind, id(selected), name)
                        }
                        if (detailFooter != null) {
                            Column(Modifier.heightIn(max = footerLimit).verticalScroll(rememberScrollState())) {
                                detailFooter(selected)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun BoxScope.ShelfDrawer(
    title: String,
    label: String,
    close: () -> Unit,
    backTag: String = "entryBack",
    backArrow: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val compact = LocalShellCompact.current
    ShelfDetail(close)
    val back = stringResource(Res.string.shelf_back)
    val backFocus = remember { FocusRequester() }
    Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = .25f))
        .clickable(interactionSource = null, indication = null, onClickLabel = back, onClick = close))
    val panel = if (compact) Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(.92f)
        else Modifier.align(Alignment.CenterEnd).width(400.dp).fillMaxHeight()
    PageSurface(panel.semantics { paneTitle = title }, fullPage = compact,
        shadowElevation = 16.dp,
        shape = if (compact) RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp) else RoundedCornerShape(0.dp)) {
        Column(Modifier.readingSurface(compact)) {
            Row(Modifier.fillMaxWidth().padding(start = if (compact) 16.dp else 24.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                CompactDetailSearch()
                StitchIconButton(close, Modifier.size(if (compact) 48.dp else 36.dp).focusRequester(backFocus).testTag(backTag)
                    .semantics { contentDescription = back }) { StitchIcon(if (backArrow) Glyph.Back else Glyph.Close) }
            }
            LaunchedEffect(title) { backFocus.requestFocus() }
            HorizontalDivider()
            content()
        }
    }
}

@Composable
internal fun EntryDialog(
    title: String,
    dirty: Boolean,
    valid: Boolean,
    onDismiss: () -> Unit,
    onSave: suspend () -> Unit,
    findDuplicate: () -> DuplicateEntry? = { null },
    saveTag: String = "saveEntry",
    content: @Composable ColumnScope.() -> Unit,
) {
    var discard by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var linked by remember { mutableStateOf(false) }
    var duplicate by remember { mutableStateOf<DuplicateEntry?>(null) }
    val scope = rememberCoroutineScope()
    fun close() {
        when {
            saving -> return
            duplicate != null -> duplicate = null
            discard -> discard = false
            dirty -> discard = true
            else -> onDismiss()
        }
    }
    val add = LocalAddDraft.current
    fun save(confirmed: DuplicateEntry? = null) {
        if (saving || !valid) return
        val current = findDuplicate()
        if (current != null && current != confirmed) {
            duplicate = current
            return
        }
        duplicate = null
        saving = true
        failed = false
        scope.launch {
            try {
                linked = false
                onSave()
                if (add == null) onDismiss()
            } catch (_: app.momently.media.AlreadyLinked) {
                linked = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            } finally {
                saving = false
            }
        }
    }
    EditorSurface(::close, Modifier.widthIn(max = 500.dp).imePadding()) {
        val formScroll = rememberScrollState()
        val match = duplicate
        // Keep one dialog and one focus owner. The editor holds the draft while the prompt is visible.
        if (match != null) {
            DuplicateConfirmation(match, { duplicate = null }, { save(match) })
        } else if (discard) {
            DraftDecision(
                stringResource(Res.string.confirm_discard), stringResource(Res.string.discard),
                edit = { discard = false }, confirm = onDismiss,
            )
        } else if (add != null) {
            AddForm(add, valid, saving, saveTag, ::close, { save() }) {
                content()
                if (failed || linked) Text(stringResource(if (linked) Res.string.add_linked else Res.string.save_error),
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
                if (saving) BusyBar(Modifier.fillMaxWidth())
            }
        } else {
            Column(Modifier.verticalScroll(formScroll).padding(Gutter),
                verticalArrangement = Arrangement.spacedBy(Gap)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                content()
                if (failed) Text(stringResource(Res.string.save_error),
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
                if (saving) BusyBar(Modifier.fillMaxWidth())
                StitchButton(
                    onClick = { save() },
                    enabled = valid && !saving,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(saveTag),
                ) { Text(stringResource(Res.string.save_local)) }
                StitchTextButton(::close, Modifier.fillMaxWidth().testTag("cancelEntry"), enabled = !saving) {
                    Text(stringResource(Res.string.cancel_label))
                }
            }
        }
    }
}

@Composable
internal fun RatingField(value: String, onChange: (String) -> Unit) {
    val invalid = value.isNotBlank() && parseRating(value.trim()) == null
    StitchTextField(value, onChange, Modifier.fillMaxWidth(), singleLine = true, isError = invalid,
        label = { Text(stringResource(Res.string.rating_range)) })
    if (invalid) Text(stringResource(Res.string.rating_error), color = MaterialTheme.colorScheme.error)
}

@Composable
internal fun FavoriteField(value: Boolean, onChange: (Boolean) -> Unit) {
    StitchChoice(value, { onChange(!value) }, { Text(stringResource(Res.string.filter_favorites)) })
}
