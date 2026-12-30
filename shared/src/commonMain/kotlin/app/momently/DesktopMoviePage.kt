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
internal fun DesktopMoviePage(
    movie: Movie, library: MovieLibrary, watches: List<Watch>, back: () -> Unit, edit: (Editor, String?) -> Unit,
    filteredOut: Boolean, clearFilters: () -> Unit, saving: Boolean, failed: Boolean,
    changeSeen: (Boolean) -> Unit, toggleFavorite: () -> Unit, review: () -> Unit,
) {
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
    Column(Modifier.fillMaxSize()) {
        DesktopDetailHeader(movie.title, "movieBack", back, { edit(Editor.Metadata, null) }, "editMovie",
            stringResource(Res.string.movie_page_watch), "logWatch", log, !saving, backModifier = Modifier.focusRequester(backFocus)) {
            Box {
                val label = stringResource(Res.string.film_more)
                StitchIconButton({ more = true }, Modifier.size(32.dp).testTag("movieMore").semantics { contentDescription = label }) {
                    StitchIcon(Glyph.More)
                }
                StitchMenu(more, { more = false }) {
                    StitchMenuItem({ Text(stringResource(if (movie.favorite) Res.string.favorite_remove else Res.string.favorite_add)) },
                        onClick = { more = false; toggleFavorite() }, enabled = !saving, modifier = Modifier.testTag("favorite"),
                        leadingIcon = { StitchIcon(Glyph.Heart) })
                }
            }
        }
        LaunchedEffect(Unit) { backFocus.requestFocus() }
        LazyColumn(Modifier.widthIn(max = 1024.dp).fillMaxWidth().weight(1f).testTag("movieDetails"),
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 80.dp)) {
            item("summary") {
                if (filteredOut) {
                    Text(stringResource(Res.string.filtered_out), Modifier.testTag("movieFilteredOut"))
                    StitchTextButton(clearFilters) { Text(stringResource(Res.string.clear_filters)) }
                }
                if (failed) Text(stringResource(Res.string.save_error),
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = colors.error)
                val credit = listOfNotNull(
                    director.takeIf { it.isNotBlank() }?.let { stringResource(Res.string.movie_directors) + "  " + it },
                    info?.countries?.takeIf { it.isNotBlank() }?.let { stringResource(Res.string.movie_page_region) + "  " + it },
                    genres.takeIf { it.isNotBlank() }?.let { stringResource(Res.string.movie_genres) + "  " + it },
                ).joinToString(" · ")
                DesktopDetailHero(ref, movie.title,
                    stringResource(if (movie.watched) Res.string.filter_watched else Res.string.filter_later),
                    movie.rating, movie.year, source != null,
                    facts.originalTitle.ifBlank { info?.original.orEmpty() }.takeIf { it != movie.title && it.isNotBlank() },
                    credit.takeIf { it.isNotBlank() }, facts.synopsis.ifBlank { source?.description.orEmpty() }.takeIf { it.isNotBlank() },
                    listOf(
                        DetailMetric(Glyph.Play, stringResource(Res.string.movie_page_count),
                            stringResource(Res.string.film_watch_count, watches.size)),
                        DetailMetric(Glyph.Clock, stringResource(Res.string.movie_page_runtime),
                            runtime?.let { stringResource(Res.string.duration_minutes, it.toString()) } ?: "—"),
                        DetailMetric(Glyph.Calendar, stringResource(Res.string.movie_page_latest),
                            watches.firstOrNull()?.date?.toString() ?: "—"),
                        DetailMetric(Glyph.Server, stringResource(Res.string.movie_page_local),
                            stringResource(Res.string.film_source_count, movie.editions.size)),
                    ))
                Spacer(Modifier.height(24.dp))
            }
            item("tabs") {
                DesktopDetailTabs(listOf(
                    DetailTab(stringResource(Res.string.movie_page_records), Glyph.Movie, "movieRecords"),
                    DetailTab(stringResource(Res.string.movie_page_credits), Glyph.Library, "movieCredits"),
                    DetailTab(stringResource(Res.string.movie_page_profile), Glyph.Heart, "movieProfile"),
                ), tab) { tab = it }
                Spacer(Modifier.height(16.dp))
            }
            item("panel") {
                Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                    when (tab) {
                        0 -> {
                            MovieCuts(movie, library)
                            MovieLogs(movie, watches, info?.minutes, log) { edit(Editor.Edit, it) }
                            MovieSourceReview(movie.id)
                        }
                        1 -> MovieCredits(movie, source, director)
                        else -> DesktopMovieProfile(movie, watches, saving, changeSeen, edit, review)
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
    val store = LocalMovieSources.current
    val accounts = store?.let { remember(it) { it.profiles.catch { emit(emptyList()) } }.collectAsState(emptyList()).value }.orEmpty()
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        MoviePageHeading(stringResource(Res.string.movie_page_versions), stringResource(Res.string.movie_page_shared)) {
            SettingsAction(stringResource(Res.string.movie_page_compare), "movieEditions", Glyph.Unfold) { board = true }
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
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically,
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
                    val records = movie.watches.filter { it.editionId == edition.id }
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
    var limit by rememberSaveable { mutableIntStateOf(10) }
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val count = stringResource(Res.string.film_watch_count, watches.size)
        MoviePageHeading(stringResource(Res.string.movie_page_history), action = {
            SettingsAction(stringResource(Res.string.movie_page_add), "movieNewWatch", Glyph.Plus, click = log)
        }, subtitle = total?.let { stringResource(Res.string.movie_page_total, count, it.toString()) } ?: count,
            subtitleModifier = Modifier.testTag("movieHistory"))
        if (watches.isNotEmpty()) ShelfRows {
            watches.take(limit).forEachIndexed { index, record ->
                if (index > 0) HorizontalDivider()
                val date = record.date?.toString() ?: stringResource(Res.string.unknown_date)
                Row(Modifier.fillMaxWidth().testTag("movieWatch-" + record.id).padding(horizontal = 12.dp, vertical = 8.dp),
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
