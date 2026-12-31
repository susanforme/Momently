package app.momently

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.flow.catch
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun MovieDetailPage(
    movie: Movie, library: MovieLibrary, watches: List<Watch>, back: () -> Unit, edit: (Editor, String?) -> Unit,
    filteredOut: Boolean, clearFilters: () -> Unit, saving: Boolean, failed: Boolean,
    changeSeen: (Boolean) -> Unit, toggleFavorite: () -> Unit, review: () -> Unit,
) {
    val compact = LocalShellCompact.current
    val gutter = if (compact) 16.dp else 24.dp
    val ref = MediaRef(MediaKind.MOVIE, movie.id)
    val store = LocalSources.current.store
    val links by remember(store, ref) { store.links(ref).catch { emit(emptyList()) } }.collectAsState(emptyList())
    val source = links.firstOrNull { it.provider == ProviderId.TMDB }
    val info = source?.screen
    val facts = movie.details
    val director = facts.directors.ifBlank { info?.creators.orEmpty() }
    val genres = facts.genres.ifBlank { info?.genres.orEmpty() }
    val runtime = movie.listEdition()?.runtimeMinutes ?: info?.minutes
    val backFocus = remember { FocusRequester() }
    var more by remember { mutableStateOf(false) }
    var tab by rememberSaveable(movie.id) { mutableIntStateOf(0) }
    val log = { edit(Editor.Watch, null) }
    val colors = MaterialTheme.colorScheme
    val moreActions: @Composable () -> Unit = {
        Box {
            val label = stringResource(Res.string.film_more)
            StitchIconButton({ more = true }, Modifier.size(if (compact) 48.dp else 32.dp).testTag("movieMore").semantics { contentDescription = label }) {
                StitchIcon(Glyph.More)
            }
            val search = LocalLibrarySearch.current
            val showSearch = compact && LocalDesktopWindow.current == null && !LocalSearchPreview.current
            StitchMenu(more, { more = false }) {
                if (compact) {
                    if (showSearch && search != null) StitchMenuItem({ Text(stringResource(Res.string.library_search)) },
                        onClick = { more = false; search.show() }, leadingIcon = { StitchIcon(Glyph.Search) },
                        modifier = Modifier.testTag("detailSearch"))
                    StitchMenuItem({ Text(stringResource(Res.string.edit_movie)) },
                        onClick = { more = false; edit(Editor.Metadata, null) }, leadingIcon = { StitchIcon(Glyph.Edit) },
                        modifier = Modifier.testTag("editMovie"))
                    StitchMenuItem({ Text(stringResource(Res.string.edit_rating)) },
                        onClick = { more = false; edit(Editor.Rating, null) }, leadingIcon = { StitchIcon(Glyph.Star) },
                        modifier = Modifier.testTag("editRating"))
                }
                StitchMenuItem({ Text(stringResource(if (movie.favorite) Res.string.favorite_remove else Res.string.favorite_add)) },
                    onClick = { more = false; toggleFavorite() }, enabled = !saving, modifier = Modifier.testTag("favorite"),
                    leadingIcon = { StitchIcon(Glyph.Heart) })
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
        DesktopDetailHeader(movie.title, "movieBack", back, { edit(Editor.Metadata, null) }, "editMovie",
            stringResource(Res.string.movie_page_watch), "logWatch", log, !saving, backModifier = Modifier.focusRequester(backFocus)) {
            moreActions()
        }
        if (!compact) LaunchedEffect(Unit) { backFocus.requestFocus() }
        LazyColumn(Modifier.widthIn(max = 1024.dp).fillMaxWidth().weight(1f).testTag("movieDetails"),
            contentPadding = PaddingValues(start = gutter, end = gutter, top = gutter, bottom = if (compact) 96.dp else 80.dp)) {
            item("summary") {
                if (filteredOut) {
                    Text(stringResource(Res.string.filtered_out), Modifier.testTag("movieFilteredOut"))
                    StitchTextButton(clearFilters) { Text(stringResource(Res.string.clear_filters)) }
                }
                if (failed) Text(stringResource(Res.string.save_error),
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = colors.error)
                val credit = listOfNotNull(
                    director.takeIf { it.isNotBlank() }?.let { stringResource(Res.string.movie_directors) + "  " + it },
                    info?.countries?.takeIf { !compact && it.isNotBlank() }?.let { stringResource(Res.string.movie_page_region) + "  " + it },
                    genres.takeIf { it.isNotBlank() }?.let { if (compact) it else stringResource(Res.string.movie_genres) + "  " + it },
                ).joinToString(" · ")
                DesktopDetailHero(ref, movie.title,
                    stringResource(if (movie.watched) Res.string.filter_watched else Res.string.filter_later),
                    movie.rating, movie.year,
                    facts.originalTitle.ifBlank { info?.original.orEmpty() }.takeIf { it != movie.title && it.isNotBlank() },
                    credit.takeIf { it.isNotBlank() }, facts.synopsis.ifBlank { source?.description.orEmpty() }.takeIf { it.isNotBlank() },
                    listOf(
                        DetailMetric(Glyph.Play, stringResource(Res.string.movie_page_count),
                            stringResource(Res.string.film_watch_count, watches.size)),
                        DetailMetric(Glyph.Clock, stringResource(Res.string.movie_page_runtime),
                            runtime?.let { stringResource(Res.string.duration_minutes, it.toString()) } ?: "—"),
                        DetailMetric(Glyph.Calendar, stringResource(Res.string.movie_page_latest),
                            watches.firstOrNull()?.date?.let { if (compact) CollectionDate(it) else it.toString() } ?: "—"),
                        DetailMetric(Glyph.Server, stringResource(Res.string.movie_page_local),
                            stringResource(Res.string.film_source_count, movie.editions.size)),
                    ))
                Spacer(Modifier.height(gutter))
            }
            item("tabs") {
                ScreenDetailTabs(listOf(
                    DetailTab(stringResource(Res.string.movie_page_records), Glyph.Movie, "movieRecords"),
                    DetailTab(stringResource(Res.string.movie_page_credits), Glyph.Library, "movieCredits"),
                    DetailTab(stringResource(Res.string.movie_page_profile), Glyph.Heart, "movieProfile"),
                ), tab) { tab = it }
                Spacer(Modifier.height(if (compact) 12.dp else 16.dp))
            }
            item("panel") {
                Column(verticalArrangement = Arrangement.spacedBy(gutter)) {
                    when (tab) {
                        0 -> {
                            MovieCuts(movie, library)
                            MovieLogs(movie, watches, info?.minutes, log) { edit(Editor.Edit, it) }
                            MovieSourceReview(movie.id)
                        }
                        1 -> MovieCredits(movie, source, director)
                        else -> if (compact) {
                            val dated = watches.mapNotNull { it.date }
                            CompactProfile(stringResource(Res.string.movie_page_personal),
                                stringResource(Res.string.movie_page_first) to (dated.lastOrNull()?.toString() ?: "—"),
                                stringResource(Res.string.movie_page_latest) to (dated.firstOrNull()?.toString() ?: "—"),
                                movie.details.review, "filmReview", "editShortReview", review) { moreActions() }
                            if (watches.isEmpty()) MovieStatusChoice(movie.watched, !saving, inDetails = true, choose = changeSeen)
                        } else DesktopMovieProfile(movie, watches, saving, changeSeen, edit, review)
                    }
                }
            }
            item("sources") {
                Column(Modifier.padding(top = 16.dp)) {
                    TmdbRecord(ref)
                    if (tab != 0) CompositionLocalProvider(LocalMovieGallery provides (tab == 2)) {
                        EntryMetadata(MediaKind.MOVIE, movie.id, movie.title)
                    }
                }
            }
        }
    }
}

@Composable
internal fun MoviePageHeading(text: String, subtitle: String? = null, subtitleModifier: Modifier = Modifier, action: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            if (!subtitle.isNullOrBlank()) Text(subtitle, subtitleModifier, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        action()
    }
}

@Composable
private fun MovieCuts(movie: Movie, library: MovieLibrary) {
    var board by rememberSaveable { mutableStateOf(false) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var editing by remember { mutableStateOf<MovieEdition?>(null) }
    val compact = LocalShellCompact.current
    val store = LocalMovieSources.current
    val accounts = store?.let { remember(it) { it.profiles.catch { emit(emptyList()) } }.collectAsState(emptyList()).value }.orEmpty()
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp)) {
        MoviePageHeading(stringResource(Res.string.movie_page_versions)) {
            if (compact) {
                StitchTextButton({ board = true }, Modifier.testTag("movieEditions"),
                    contentPadding = PaddingValues(4.dp)) {
                    StitchIcon(Glyph.Unfold, Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(Res.string.movie_page_compare), style = MaterialTheme.typography.labelSmall)
                }
            } else SettingsAction(stringResource(Res.string.movie_page_compare), "movieEditions", Glyph.Unfold) { board = true }
        }
        ShelfRows {
            if (movie.editions.isEmpty()) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(Res.string.board_no_cuts), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant)
                    SettingsAction(stringResource(Res.string.edition_add), "movieAddEdition", Glyph.Plus) { adding = true }
                }
            }
            movie.editions.forEachIndexed { index, edition ->
                val cut = edition.details
                val profile = accounts.find { it.id == cut.binding?.profileId }
                if (index > 0) HorizontalDivider()
                val records = movie.watches.filter { it.editionId == edition.id }
                if (compact) CompactMovieEdition(edition, profile?.name, profile?.kind?.mark, records) { editing = edition }
                else Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(40.dp).background(colors.surfaceContainerLow, MovieCorner), contentAlignment = Alignment.Center) {
                        if (profile != null) SourceIcon(profile.kind.mark, 24.dp)
                        else StitchIcon(Glyph.Backup, tint = colors.onSurfaceVariant)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                            Text(cut.name, style = MaterialTheme.typography.titleMedium)
                            if (profile != null) MovieChip(profile.kind.label + " · " + profile.name)
                            cut.runtimeMinutes?.let { MovieChip(stringResource(Res.string.duration_minutes, it.toString())) }
                        }
                        cut.fileRef?.let {
                            Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant, fontFamily = FontFamily.Monospace)
                        }
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(stringResource(Res.string.record_viewings, records.size), style = MaterialTheme.typography.labelMedium)
                        records.mapNotNull { it.date }.maxOrNull()?.let {
                            Text(it.toString(), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        }
                    }
                    val action = stringResource(Res.string.edit_label) + " · " + cut.name
                    StitchIconButton({ editing = edition }, Modifier.size(32.dp).testTag("movieCut-" + edition.id)
                        .semantics { contentDescription = action }) { StitchIcon(Glyph.More) }
                }
            }
        }
    }
    if (board) MovieVersionBoard(movie, library, { board = false }) { if (it == null) adding = true else editing = it }
    if (adding || editing != null) EditionDialog(movie, library, editing) { adding = false; editing = null }
}

@Composable
private fun MovieChip(text: String) {
    Text(text, Modifier.background(MaterialTheme.colorScheme.surfaceContainerLow, MaterialTheme.shapes.small)
        .padding(horizontal = 8.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall)
}

@Composable
private fun MovieLogs(movie: Movie, watches: List<Watch>, runtime: Int?, log: () -> Unit, edit: (String) -> Unit) {
    val cuts = remember(movie.editions) { movie.editions.associateBy { it.id } }
    fun minutes(watch: Watch) = if (watch.editionId == null) runtime else cuts[watch.editionId]?.details?.runtimeMinutes
    val total = remember(watches, cuts, runtime) {
        watches.mapNotNull(::minutes).takeIf { it.isNotEmpty() && it.size == watches.size }?.sumOf { it.toLong() }
    }
    val compact = LocalShellCompact.current
    var limit by rememberSaveable { mutableIntStateOf(if (compact) 3 else 10) }
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp)) {
        val count = stringResource(Res.string.film_watch_count, watches.size)
        if (compact) {
            val duration = total?.let { stringResource(Res.string.duration_minutes, it.toString()) }
            MoviePageHeading(stringResource(Res.string.movie_page_history)) {
                Text(listOfNotNull(count, duration).joinToString(" · "), Modifier.testTag("movieHistory"),
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
            }
        } else MoviePageHeading(stringResource(Res.string.movie_page_history), action = {
            SettingsAction(stringResource(Res.string.movie_page_add), "movieNewWatch", Glyph.Plus, click = log)
        }, subtitle = total?.let { stringResource(Res.string.movie_page_total, count, it.toString()) } ?: count,
            subtitleModifier = Modifier.testTag("movieHistory"))
        if (watches.isNotEmpty()) ShelfRows {
            watches.take(limit).forEachIndexed { index, record ->
                if (index > 0) HorizontalDivider()
                val date = record.date?.toString() ?: stringResource(Res.string.unknown_date)
                if (compact) {
                    val caption = listOfNotNull(cuts[record.editionId]?.details?.name, record.note)
                        .filter(String::isNotBlank).joinToString(" · ")
                    CompactWatch("movieWatch-" + record.id, if (index == 0) "editWatch" else "editWatch-" + record.id,
                        caption, date, minutes(record)?.let { stringResource(Res.string.duration_minutes, it.toString()) }) {
                        edit(record.id)
                    }
                } else Row(Modifier.fillMaxWidth().testTag("movieWatch-" + record.id).padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(date, style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace,
                        color = colors.onSurfaceVariant)
                    FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp),
                        itemVerticalAlignment = Alignment.CenterVertically) {
                        cuts[record.editionId]?.let { MovieChip(it.details.name) }
                        if (record.note.isNotBlank()) Text(record.note, style = MaterialTheme.typography.bodySmall,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    minutes(record)?.let { Text(stringResource(Res.string.duration_minutes, it.toString()),
                        style = MaterialTheme.typography.labelMedium) }
                    val action = stringResource(Res.string.edit_watch) + " · " + date
                    StitchIconButton({ edit(record.id) }, Modifier.size(32.dp)
                        .testTag(if (index == 0) "editWatch" else "editWatch-" + record.id)
                        .semantics { contentDescription = action }) { StitchIcon(Glyph.Edit, Modifier.size(16.dp)) }
                }
            }
            if (limit < watches.size) StitchTextButton({ limit += 20 }, Modifier.testTag("movieMoreHistory")) {
                Text(stringResource(Res.string.record_more))
            }
        }
    }
}
