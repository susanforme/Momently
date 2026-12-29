package app.momently

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import app.momently.data.servers.TokenVault
import app.momently.data.servers.openServers
import app.momently.media.MediaKind
import app.momently.media.MediaLibrary
import app.momently.media.Movie
import app.momently.media.MovieLibrary
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

private object MoviePage : NavigationEventInfo()

private val MediaKind.tabTag: String
    get() = when (this) {
        MediaKind.MOVIE -> "categoryMovies"
        MediaKind.GAME -> "categoryGames"
        MediaKind.SERIES -> "categorySeries"
        MediaKind.MUSIC -> "categoryMusic"
    }

@Composable
fun App(
    library: MediaLibrary,
    files: BackupFiles,
    serverPermissions: @Composable () -> Unit = {},
    vault: TokenVault? = null,
    schedule: (Boolean) -> Unit = {},
) {
    val scheduler by rememberUpdatedState(schedule)
    val servers = remember(library, vault) { openServers(library.servers, vault) { scheduler(it) } }
    LaunchedEffect(servers) { servers.maintain() }
    DisposableEffect(servers) { onDispose { servers.close() } }
    var serversOpen by rememberSaveable { mutableStateOf(false) }
    var backupOpen by rememberSaveable { mutableStateOf(false) }
    var page by rememberSaveable { mutableStateOf(MediaKind.MOVIE) }
    val pages = rememberSaveableStateHolder()
    var searching by remember { mutableStateOf(false) }
    var pendingId by rememberSaveable { mutableStateOf<String?>(null) }
    val request = pendingId?.let { OpenEntry(it) { pendingId = null } }
    val initialTab = remember { FocusRequester() }
    val tabs = @Composable { compact: Boolean ->
        CollectionTabs(
            page, initialTab, compact,
            search = { searching = true },
            backup = { backupOpen = true },
            servers = { serversOpen = true },
        ) {
            pendingId = null
            page = it
        }
    }
    WithMetadata(library.enrichment, files) {
        Surface(Modifier.fillMaxSize()) {
            if (serversOpen) {
                Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                    ServerScreen(servers, serverPermissions) { serversOpen = false }
                }
                return@Surface
            }
            if (backupOpen) {
                Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                    BackupScreen(library.backup, files) { backupOpen = false }
                }
                return@Surface
            }
            if (searching) LibrarySearch(library, dismiss = { searching = false }) {
                page = it.kind
                pendingId = it.id
                searching = false
            }
            BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().onPreviewKeyEvent {
                if (it.type == KeyEventType.KeyDown && (it.isCtrlPressed || it.isMetaPressed) && it.key == Key.K) {
                    searching = true
                    true
                } else false
            }) {
                val compact = maxWidth < 840.dp
                LaunchedEffect(Unit) {
                    if (!compact) initialTab.requestFocus()
                }
                Column {
                    if (!compact) tabs(compact)
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        pages.SaveableStateProvider(page.name) {
                            when (page) {
                                MediaKind.MOVIE -> RecordFeed(library.movies.entries) { MovieShelf(library.movies, it, request) }
                                MediaKind.GAME -> GameShelf(library.games, request)
                                MediaKind.SERIES -> SeriesShelf(library.series, request)
                                MediaKind.MUSIC -> MusicShelf(library.music, request)
                            }
                        }
                    }
                    if (compact) tabs(compact)
                }
            }
        }
    }
}

@Composable
private fun CollectionTabs(
    current: MediaKind,
    initialTab: FocusRequester,
    compact: Boolean,
    search: () -> Unit,
    backup: () -> Unit,
    servers: () -> Unit,
    select: (MediaKind) -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            MediaKind.entries.forEach { page ->
                Tab(
                    selected = page == current,
                    onClick = { select(page) },
                    modifier = Modifier.weight(1f).testTag(page.tabTag)
                        .then(if (page == current) Modifier.focusRequester(initialTab) else Modifier),
                    selectedContentColor = MaterialTheme.colorScheme.primary,
                    unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ) {
                    Text(
                        page.label(),
                        Modifier.padding(vertical = 14.dp),
                        fontWeight = if (page == current) FontWeight.Bold else FontWeight.Normal,
                    )
                    if (page == current) HorizontalDivider(thickness = 3.dp, color = MaterialTheme.colorScheme.primary)
                }
            }
            val searchLabel = stringResource(Res.string.search_action)
            val serversLabel = stringResource(Res.string.server_action)
            val backupLabel = stringResource(Res.string.backup_action)
            val action = Modifier.align(Alignment.CenterVertically).sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            if (compact) {
                IconButton(search, action.testTag("librarySearch").semantics { contentDescription = searchLabel }) {
                    val ink = LocalContentColor.current
                    Canvas(Modifier.size(24.dp)) {
                        val unit = size.width / 24f
                        drawCircle(ink, 7 * unit, Offset(10 * unit, 10 * unit), style = Stroke(2 * unit))
                        drawLine(ink, Offset(15 * unit, 15 * unit), Offset(21 * unit, 21 * unit), 2 * unit, StrokeCap.Round)
                    }
                }
                var expanded by remember { mutableStateOf(false) }
                val moreLabel = stringResource(Res.string.library_more)
                Box(action) {
                    IconButton({ expanded = true }, Modifier.testTag("libraryMore").semantics { contentDescription = moreLabel }) {
                        val ink = LocalContentColor.current
                        Canvas(Modifier.size(24.dp)) {
                            for (x in 1..3) drawCircle(ink, size.width / 12f, Offset(size.width * x / 4f, center.y))
                        }
                    }
                    DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                        DropdownMenuItem({ Text(serversLabel) }, { expanded = false; servers() }, Modifier.testTag("libraryServers"))
                        DropdownMenuItem({ Text(backupLabel) }, { expanded = false; backup() }, Modifier.testTag("libraryBackup"))
                    }
                }
            } else {
                TextButton(search, action.testTag("librarySearch")) { Text(searchLabel) }
                TextButton(servers, action.testTag("libraryServers")) { Text(serversLabel) }
                TextButton(backup, action.testTag("libraryBackup")) { Text(backupLabel) }
            }
        }
    }
}

internal enum class Editor { New, Watch, Edit, Rating, Metadata }
private enum class Filter { All, Watched, Later, Favorites }

@Composable
private fun MovieShelf(library: MovieLibrary, movies: List<Movie>, request: OpenEntry?) {
    var timeline by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(Filter.All) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var editor by rememberSaveable { mutableStateOf<Editor?>(null) }
    var watchId by rememberSaveable { mutableStateOf<String?>(null) }
    val filtered = remember(query, filter, movies) {
        val term = query.trim()
        movies.filter {
            it.title.contains(term, ignoreCase = true) && when (filter) {
                Filter.All -> true
                Filter.Watched -> it.watched
                Filter.Later -> !it.watched
                Filter.Favorites -> it.favorite
            }
        }
    }
    val listState = rememberLazyListState()
    val search = remember { FocusRequester() }
    LaunchedEffect(request?.id) {
        if (request != null) {
            timeline = false
            query = ""
            filter = Filter.All
            selectedId = request.id
            listState.requestScrollToItem(1 + movies.indexOfFirst { it.id == request.id })
            request.consumed()
        }
    }
    if (timeline) {
        ViewingHistory(movies, onBack = { timeline = false }) { movieId, id ->
            selectedId = movieId
            watchId = id
            editor = Editor.Edit
        }
        val movie = movies.firstOrNull { it.id == selectedId }
        if (editor == Editor.Edit && movie != null) {
            MovieEditor(
                library, movies, Editor.Edit, movie, watchId,
                onDismiss = { editor = null },
                onSaved = { editor = null },
            )
        }
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp
        val selected = movies.firstOrNull { it.id == selectedId } ?: filtered.firstOrNull()?.takeIf { wide }
        val showList = wide || selected == null
        if (LocalNavigationEventDispatcherOwner.current != null) {
            NavigationBackHandler(
                state = rememberNavigationEventState(MoviePage),
                isBackEnabled = !showList && editor == null,
            ) { selectedId = null }
        }
        if (movies.isEmpty()) {
            EmptyShelf { editor = Editor.New }
        } else {
            Row(Modifier.fillMaxSize().onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || editor != null) return@onPreviewKeyEvent false
                when {
                    event.key == Key.Escape && !showList -> { selectedId = null; true }
                    showList && (event.isCtrlPressed || event.isMetaPressed) && event.key == Key.F -> {
                        search.requestFocus()
                        true
                    }
                    else -> false
                }
            }) {
                if (showList) {
                    Column(if (wide) Modifier.width(380.dp) else Modifier.fillMaxWidth()) {
                        Column(
                            Modifier.heightIn(max = this@BoxWithConstraints.maxHeight * 0.5f)
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = Gutter, vertical = Gap),
                        ) {
                            FlowRow(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Brand()
                                TextButton({ timeline = true }, Modifier.testTag("timeline")) {
                                    Text(stringResource(Res.string.shelf_history))
                                }
                            }
                            OutlinedTextField(
                                query, { query = it; selectedId = null },
                                Modifier.fillMaxWidth().focusRequester(search).testTag("search"),
                                label = { Text(stringResource(Res.string.movie_search)) },
                                singleLine = true,
                            )
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Filter.entries.forEach { option ->
                                    FilterChip(filter == option, { filter = option; selectedId = null }, {
                                        Text(stringResource(when (option) {
                                            Filter.All -> Res.string.filter_all
                                            Filter.Watched -> Res.string.filter_watched
                                            Filter.Later -> Res.string.filter_later
                                            Filter.Favorites -> Res.string.filter_favorites
                                        }))
                                    }, Modifier.testTag("filter${option.name}"))
                                }
                            }
                        }
                        HorizontalDivider()
                        LazyColumn(Modifier.weight(1f), state = listState, contentPadding = PaddingValues(Gap)) {
                            item {
                                Text(
                                    stringResource(Res.string.library_label) + "  ·  " + filtered.size,
                                    Modifier.padding(Gap), style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (filtered.isEmpty()) {
                                item {
                                    Text(stringResource(Res.string.no_match), Modifier.padding(Gap))
                                    TextButton({ query = ""; filter = Filter.All }) {
                                        Text(stringResource(Res.string.clear_filters))
                                    }
                                }
                            }
                            items(filtered, key = { it.id }) { movie ->
                                MovieRow(movie, selected?.id == movie.id) { selectedId = movie.id }
                            }
                        }
                        Button(
                            { editor = Editor.New },
                            Modifier.fillMaxWidth().padding(Gutter).heightIn(min = 48.dp).testTag("addMovie"),
                        ) { Text(stringResource(Res.string.add_movie)) }
                    }
                }
                if (wide) VerticalDivider()
                if (selected != null) {
                    key(selected.id) {
                        MovieDetails(
                            movie = selected,
                            compact = !wide,
                            onBack = { selectedId = null },
                            filteredOut = filtered.none { it.id == selected.id },
                            clearFilters = { query = ""; filter = Filter.All },
                            onPosition = { library.setPosition(selected.id, it) },
                            onSeen = { seen ->
                                selectedId = selected.id
                                library.setSeenWithoutHistory(selected.id, seen)
                            },
                            onFavorite = { favorite ->
                                selectedId = selected.id
                                library.setFavorite(selected.id, favorite)
                            },
                        ) { mode, watch ->
                            selectedId = selected.id
                            watchId = watch
                            editor = mode
                        }
                    }
                }
            }
        }
        editor?.let { mode ->
            MovieEditor(
                library, movies, mode, selected, watchId,
                onDismiss = { editor = null },
                onSaved = { id -> selectedId = id; editor = null },
            )
        }
    }
}

@Composable
internal fun Brand() {
    Text(
        stringResource(Res.string.app_name),
        style = MaterialTheme.typography.headlineMedium,
        color = MaterialTheme.colorScheme.primary,
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.Bold,
    )
}

@Composable
private fun EmptyShelf(onAdd: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 480.dp).verticalScroll(rememberScrollState()).padding(Gutter),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Gutter),
        ) {
            Brand()
            FilmFrame()
            Text(stringResource(Res.string.start_title), style = MaterialTheme.typography.headlineSmall)
            Text(
                stringResource(Res.string.start_hint), textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(onAdd, Modifier.heightIn(min = 48.dp).testTag("addMovie")) {
                Text(stringResource(Res.string.add_first_movie))
            }
        }
    }
}

@Composable
private fun MovieRow(movie: Movie, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        selected = selected, onClick = onClick, shape = PanelShape,
        color = if (selected) colors.primaryContainer else colors.surface,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(Gap),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Gap),
        ) {
            Column(Modifier.weight(1f)) {
                Text(movie.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val status = when {
                    !movie.watched -> stringResource(Res.string.filter_later)
                    else -> movie.watches.mapNotNull { it.date }.maxOrNull()?.toString()
                        ?: stringResource(Res.string.filter_watched)
                }
                val favorite = if (movie.favorite) stringResource(Res.string.favorite_label) else null
                Text(listOfNotNull(movie.year, status, favorite).joinToString("  ·  "), style = MaterialTheme.typography.bodySmall)
            }
            movie.rating?.let { Text(ratingText(it), fontWeight = FontWeight.Bold) }
        }
    }
}

@Composable
private fun MovieDetails(
    movie: Movie,
    compact: Boolean,
    onBack: () -> Unit,
    filteredOut: Boolean,
    clearFilters: () -> Unit,
    onPosition: suspend (Long) -> Unit,
    onSeen: suspend (Boolean) -> Unit,
    onFavorite: suspend (Boolean) -> Unit,
    onEdit: (Editor, String?) -> Unit,
) {
    val watches = remember(movie.watches) { movie.watches.sortedByDescending { it.date } }
    val latest = watches.firstOrNull()?.date
    val scope = rememberCoroutineScope()
    var saving by remember(movie.id) { mutableStateOf(false) }
    var failed by remember(movie.id) { mutableStateOf(false) }
    fun update(action: suspend () -> Unit) {
        if (saving) return
        saving = true
        failed = false
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            } finally {
                saving = false
            }
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = Gutter)) {
        if (compact) TextButton(onBack) { Text(stringResource(Res.string.back_library)) }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(vertical = Gutter)) {
            item {
                if (filteredOut) {
                    Text(stringResource(Res.string.filtered_out), style = MaterialTheme.typography.bodyMedium)
                    TextButton(clearFilters) { Text(stringResource(Res.string.clear_filters)) }
                }
                movie.year?.let { Text(it.toString(), color = MaterialTheme.colorScheme.primary) }
                Text(movie.title, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                Text(
                    when {
                        watches.isEmpty() && movie.watched -> stringResource(Res.string.seen_no_history)
                        watches.isEmpty() -> stringResource(Res.string.no_viewings)
                        latest == null -> stringResource(Res.string.watch_date_unknown)
                        else -> stringResource(Res.string.last_viewing) + "  ·  " + latest
                    },
                    Modifier.padding(vertical = Gap), color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                    TextButton({ onEdit(Editor.Metadata, null) }, Modifier.testTag("editMovie")) {
                        Text(stringResource(Res.string.edit_movie))
                    }
                    FilterChip(
                        selected = movie.favorite,
                        onClick = { update { onFavorite(!movie.favorite) } },
                        enabled = !saving,
                        modifier = Modifier.testTag("favorite"),
                        label = {
                            Text(stringResource(if (movie.favorite) Res.string.favorite_remove else Res.string.favorite_add))
                        },
                    )
                    if (watches.isEmpty()) {
                        FilterChip(
                            selected = movie.watched,
                            onClick = { update { onSeen(!movie.watched) } },
                            enabled = !saving,
                            modifier = Modifier.testTag("movieSeen"),
                            label = { Text(stringResource(if (movie.watched) Res.string.movie_mark_later else Res.string.movie_mark_seen)) },
                        )
                    }
                }
                MovieResume(movie.positionTicks, !saving) { ticks -> update { onPosition(ticks) } }
                EntryMetadata(MediaKind.MOVIE, movie.id, movie.title)
                if (failed) Text(stringResource(Res.string.save_error), color = MaterialTheme.colorScheme.error)
                Surface(shape = PanelShape, color = MaterialTheme.colorScheme.surfaceContainer) {
                    Row(Modifier.fillMaxWidth().padding(Gap), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(Res.string.my_rating), style = MaterialTheme.typography.labelMedium)
                            Text(movie.rating?.let { ratingText(it) + " / 10" } ?: stringResource(Res.string.unrated_label))
                        }
                        TextButton({ onEdit(Editor.Rating, null) }, Modifier.testTag("editRating")) {
                            Text(stringResource(if (movie.rating == null) Res.string.add_rating else Res.string.edit_rating))
                        }
                    }
                }
                Text(
                    stringResource(Res.string.history_label) + "  ·  " + watches.size,
                    Modifier.padding(vertical = Gutter), style = MaterialTheme.typography.titleMedium,
                )
            }
            items(watches, key = { it.id }) { watch ->
                HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        watch.date?.toString() ?: stringResource(Res.string.unknown_date),
                        Modifier.weight(1f), fontWeight = FontWeight.Medium,
                    )
                    TextButton({ onEdit(Editor.Edit, watch.id) }, Modifier.testTag("editWatch")) { Text(stringResource(Res.string.edit_label)) }
                }
                if (watch.note.isNotBlank()) Text(watch.note, Modifier.padding(bottom = Gap))
            }
        }
        Button(
            { onEdit(Editor.Watch, null) },
            Modifier.fillMaxWidth().padding(vertical = Gutter).heightIn(min = 48.dp).testTag("logWatch"),
        ) { Text(stringResource(if (!movie.watched) Res.string.first_viewing else Res.string.rewatch)) }
    }
}

@Composable
private fun MovieResume(ticks: Long, enabled: Boolean, save: (Long) -> Unit) {
    val seconds = ticks / 10_000_000L
    val display = (seconds / 60).toString() + ":" + (seconds % 60).toString().padStart(2, '0')
    var editing by remember(ticks) { mutableStateOf(false) }
    TextButton({ editing = true }, enabled = enabled, modifier = Modifier.testTag("movieResume")) {
        Text(stringResource(Res.string.movie_resume) + "  " + display)
    }
    if (!editing) return
    var minutes by remember { mutableStateOf((seconds / 60).toString()) }
    var remainder by remember { mutableStateOf((seconds % 60).toString()) }
    val minute = minutes.toLongOrNull()
    val second = remainder.toLongOrNull()
    val target = if (minute != null && second != null && second in 0..59) minute * 60 + second else null
    AlertDialog(
        onDismissRequest = { editing = false },
        title = { Text(stringResource(Res.string.movie_resume)) },
        text = {
            Row(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                OutlinedTextField(
                    minutes, { if (it.length <= 8 && it.all(Char::isDigit)) minutes = it },
                    Modifier.weight(1f).testTag("resumeMinutes"), singleLine = true,
                    label = { Text(stringResource(Res.string.resume_minutes)) },
                )
                OutlinedTextField(
                    remainder, { if (it.length <= 2 && it.all(Char::isDigit)) remainder = it },
                    Modifier.weight(1f).testTag("resumeSeconds"), singleLine = true, isError = (second ?: 0) > 59,
                    label = { Text(stringResource(Res.string.resume_seconds)) },
                )
            }
        },
        confirmButton = {
            TextButton({
                editing = false
                if (target != null) save(target * 10_000_000L)
            }, enabled = enabled && target != null && target != seconds, modifier = Modifier.testTag("saveResume")) {
                Text(stringResource(Res.string.save_local))
            }
        },
        dismissButton = { TextButton({ editing = false }) { Text(stringResource(Res.string.cancel_label)) } },
    )
}
