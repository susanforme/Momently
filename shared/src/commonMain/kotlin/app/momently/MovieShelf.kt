package app.momently

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import app.momently.media.MediaKind
import app.momently.media.Movie
import app.momently.media.MovieLibrary
import app.momently.resources.*
import org.jetbrains.compose.resources.stringResource
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf

private object MoviePage : NavigationEventInfo()

internal enum class Editor { New, Watch, Edit, Rating, Metadata, EditToday }
private fun Movie.matchesShelf(term: String): Boolean = with(details) {
    title.contains(term, true) || year?.toString()?.contains(term) == true ||
        originalTitle.contains(term, true) || genres.contains(term, true) ||
        directors.contains(term, true) || cast.contains(term, true) ||
        synopsis.contains(term, true) || review.contains(term, true) ||
        editions.any { it.details.name.contains(term, true) } || watches.any { it.note.contains(term, true) }
}

@Composable
internal fun MovieShelf(library: MovieLibrary, movies: List<Movie>, request: OpenEntry?) {
    var timeline by rememberSaveable { mutableStateOf(false) }
    val browsing = rememberShelfBrowsing(MediaKind.MOVIE.name)
    val field = browsing.field
    val filter = browsing.selected
    val order = browsing.order
    val query = field.text.toString()
    val filters = listOf(
        ShelfFilter<Movie>(stringResource(Res.string.filter_watched)) { it.watched },
        ShelfFilter<Movie>(stringResource(Res.string.filter_later)) { !it.watched },
        ShelfFilter<Movie>(stringResource(Res.string.filter_favorites), ShelfFacet.Favorite) { it.favorite },
        ShelfFilter<Movie>(stringResource(Res.string.shelves_rated), ShelfFacet.Rating) { it.rating != null },
        ShelfFilter<Movie>(stringResource(Res.string.shelf_unrated), ShelfFacet.Rating) { it.rating == null },
    )
    var grid by rememberSaveable { mutableStateOf(true) }
    val store = LocalMovieSources.current
    val differences by remember(store, grid) {
        if (grid || store == null) flowOf(emptySet<String>())
        else store.movieDifferences.catch { emit(emptySet()) }
    }.collectAsState(emptySet())
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var editionOwner by rememberSaveable { mutableStateOf<String?>(null) }
    var editor by rememberSaveable { mutableStateOf<Editor?>(null) }
    var listWatchId by rememberSaveable { mutableStateOf<String?>(null) }
    var watchId by rememberSaveable { mutableStateOf<String?>(null) }
    val sorted = remember(movies, order) {
        when (order) {
            0 -> movies.map { movie -> movie to movie.watches.mapNotNull { it.date }.maxOrNull() }
                .sortedByDescending { it.second }.map { it.first }
            1 -> movies.sortedBy { it.title.lowercase() }
            2 -> movies.sortedByDescending { it.year }
            3, 4 -> movies.byRating(order == 3) { it.rating }
            else -> movies
        }
    }
    val filtered = remember(sorted, query, filter) {
        val term = query.trim()
        val predicates = filter.map { filters[it - 1].accepts }
        sorted.filter { item -> predicates.all { it(item) } && (term.isEmpty() || item.matchesShelf(term)) }
    }
    val listState = rememberLazyGridState()
    val search = remember { FocusRequester() }
    val returning = remember { ShelfReturnFocus() }
    val compact = LocalShellCompact.current
    val selected = movies.firstOrNull { it.id == selectedId }
    fun reset() = browsing.reset()
    returning.Fallback(search, movies.isNotEmpty()) { key -> filtered.any { it.id == key } }
    ShelfSearchTarget(search, !timeline && selected == null && movies.isNotEmpty() && editor == null)
    LaunchedEffect(field) {
        var previous = field.text.toString()
        snapshotFlow { field.text.toString() }.collect {
            if (previous != it) listState.requestScrollToItem(0)
            previous = it
        }
    }
    LaunchedEffect(request?.id) {
        if (request != null) {
            timeline = false
            reset()
            selectedId = request.id
            request.consumed()
        }
    }
    LaunchedEffect(selectedId, filtered, compact) {
        if (selectedId != null) {
            val index = filtered.indexOfFirst { it.id == selectedId }
            if (index >= 0 && listState.layoutInfo.visibleItemsInfo.none { it.key == selectedId }) {
                val headerCount = if (!grid && !compact) 1 else 0
                listState.requestScrollToItem(index + headerCount)
            }
        }
    }

    if (timeline) {
        ViewingHistory(movies, onBack = { timeline = false }) { movieId, id ->
            selectedId = movieId
            watchId = id
            editor = Editor.Edit
        }
    } else {
        val close = { returning.returnTo(selectedId); selectedId = null }
        if (LocalNavigationEventDispatcherOwner.current != null) {
            NavigationBackHandler(
                state = rememberNavigationEventState(MoviePage),
                isBackEnabled = selected != null && editor == null,
                onBackCompleted = close,
            )
        }
        BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLowest)
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || editor != null) return@onPreviewKeyEvent false
                when {
                    event.key == Key.Escape && selected != null -> {
                        returning.returnTo(selectedId, keyboard = true)
                        selectedId = null
                        true
                    }
                    selected == null && movies.isNotEmpty() && (event.isCtrlPressed || event.isMetaPressed) && event.key == Key.F -> {
                        search.requestFocus()
                        true
                    }
                    else -> false
                }
            }) {
            val margin = if (compact) 16.dp else 24.dp
            val dateWidth = (maxWidth - 652.dp).coerceIn(100.dp, 180.dp)
            val empty = movies.isEmpty()
            val add = { editor = Editor.New }
            val behind = if (selected == null) Modifier else Modifier.clearAndSetSemantics {}.focusProperties { canFocus = false }
            if (compact || selected == null) Column(Modifier.fillMaxSize().then(behind)) {
                Column(Modifier.heightIn(max = this@BoxWithConstraints.maxHeight * .58f).verticalScroll(rememberScrollState())
                    .padding(start = margin, end = margin, top = if (compact) 6.dp else 16.dp,
                        bottom = if (compact && !empty) 4.dp else 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        CollectionBar(stringResource(Res.string.category_movie), compact, empty, grid,
                            { grid = it; listState.requestScrollToItem(0) }, { timeline = true },
                            stringResource(Res.string.add_movie), "addMovie", add)
                        if (compact) ShellCategories()
                    }
                    if (!empty) CollectionSearch(
                        compact, field, search,
                        stringResource(Res.string.film_search), "search",
                        filters,
                        listOf("filterAll", "filterWatched", "filterLater", "filterFavorites", "filterRated", "filterUnrated"), filter,
                        { browsing.toggle(it, filters); listState.requestScrollToItem(0) },
                        listOf(Res.string.film_recent, Res.string.film_title, Res.string.film_year,
                            Res.string.shelf_high_rating, Res.string.shelf_low_rating, Res.string.shelves_newest)
                            .map { stringResource(it) },
                        order, { browsing.order = it; listState.requestScrollToItem(0) },
                        history = { timeline = true },
                    )
                }
                HorizontalDivider()
                if (empty) {
                    EmptyMovieShelf(add)
                } else {
                    if (filtered.isEmpty()) {
                        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            StitchIcon(Glyph.Search, Modifier.size(30.dp), MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(stringResource(Res.string.no_match), Modifier.padding(top = 12.dp))
                            StitchTextButton(::reset) { Text(stringResource(Res.string.clear_filters)) }
                        }
                    } else {
                        val columns = when {
                            !grid -> 1
                            compact && layoutFontScale > 1.5f && this@BoxWithConstraints.maxWidth < 400.dp -> 1
                            compact -> if (this@BoxWithConstraints.maxWidth < 560.dp) 2 else 3
                            this@BoxWithConstraints.maxWidth < 1088.dp -> 4
                            else -> 5
                        }
                        LazyVerticalGrid(
                            GridCells.Fixed(columns),
                            Modifier.weight(1f).fillMaxWidth().testTag("movieCollection"),
                            state = listState,
                            contentPadding = PaddingValues(horizontal = margin, vertical = if (grid) margin else 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 16.dp),
                            verticalArrangement = Arrangement.spacedBy(if (grid) 24.dp else 0.dp),
                        ) {
                            if (!grid && !compact) item(key = "head") { MovieTableHeader(dateWidth) }
                            items(filtered, key = { it.id }) { movie ->
                                val open = { selectedId = movie.id }
                                val focus = returning.item(movie.id)
                                if (grid) MoviePoster(movie, compact, open, focus)
                                else MovieListRow(movie, compact, dateWidth, open, focus, movie.id in differences) {
                                    listWatchId = movie.id
                                    editor = Editor.Watch
                                }
                            }
                        }
                    }
                    if (compact) {
                        HorizontalDivider()
                        Box(Modifier.padding(horizontal = margin, vertical = 8.dp)) {
                            CollectionAdd(stringResource(Res.string.add_movie), "addMovie", add,
                                Modifier.fillMaxWidth().heightIn(min = 44.dp))
                        }
                    }
                }
            }
            if (selected != null) key(selected.id) {
                ShelfDetail(close, blocksRail = compact)
                if (compact) {
                    val backLabel = stringResource(Res.string.back_library)
                    Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = .45f))
                        .clickable(interactionSource = null, indication = null, onClickLabel = backLabel, onClick = close))
                }
                val panel = if (compact) Modifier.align(Alignment.BottomCenter).fillMaxWidth().heightIn(max = maxHeight * .88f)
                    else Modifier.fillMaxSize()
                Surface(
                    panel.semantics { paneTitle = selected.title },
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    shape = if (compact) RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp) else RoundedCornerShape(0.dp),
                    shadowElevation = if (compact) 16.dp else 0.dp,
                ) {
                    MovieDetails(
                        movie = selected,
                        library = library,
                        compact = compact,
                        onBack = close,
                        filteredOut = filtered.none { it.id == selected.id },
                        clearFilters = ::reset,
                        onSeen = { library.setSeenWithoutHistory(selected.id, it) },
                        onFavorite = { library.setFavorite(selected.id, it) },
                    ) { mode, watch ->
                        watchId = watch
                        editor = mode
                    }
                }
            }
        }
    }
    editionOwner?.let { owner ->
        val film = movies.firstOrNull { it.id == owner }
        if (film != null) EditionDialog(film, library, null) { editionOwner = null }
        else LaunchedEffect(owner) { editionOwner = null }
    }
    editor?.let { mode ->
        // The list action records one viewing without opening a detail drawer underneath.
        val inlineId = listWatchId
        fun finish(id: String?) {
            if (inlineId != null) returning.returnTo(inlineId)
            else if (timeline || id != null) selectedId = id.takeUnless { timeline }
            listWatchId = null
            editor = null
        }
        if (mode == Editor.New) {
            val ratingScale = personalRatingScale
            UnifiedAdd(MediaKind.MOVIE, Res.string.add_movie, { finish(null) }, { reset(); finish(it) },
                addEdition = { id -> reset(); selectedId = id; editionOwner = id },
                local = { term ->
                    movies.filter { it.matchesShelf(term) }.map {
                        AddMatch(it.id, it.title, listOfNotNull(it.year, it.details.originalTitle.takeIf(String::isNotBlank),
                            it.rating?.let { score -> ratingScale.label(score) }).joinToString(" · "))
                    }
                }) { created, cancel ->
                MovieEditor(library, movies, mode, null, null, cancel, created)
            }
        } else MovieEditor(
            library, movies, mode, if (inlineId != null) movies.firstOrNull { it.id == inlineId } else selected, watchId,
            onDismiss = { finish(null) }, onSaved = { finish(it) },
        )
    }
}
