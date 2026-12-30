package app.momently

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.draw.rotate
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.unit.dp
import app.momently.media.MediaRef
import app.momently.media.MediaKind
import app.momently.media.Movie
import app.momently.media.MovieInfo
import app.momently.media.Watch
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun MovieDetails(
    movie: Movie,
    library: app.momently.media.MovieLibrary,
    compact: Boolean,
    onBack: () -> Unit,
    filteredOut: Boolean,
    clearFilters: () -> Unit,
    onSeen: suspend (Boolean) -> Unit,
    onFavorite: suspend (Boolean) -> Unit,
    onEdit: (Editor, String?) -> Unit,
) {
    val watches = remember(movie.watches) { movie.watches.sortedByDescending { it.date } }
    val latest = watches.firstOrNull()?.date
    val edition = movie.listEdition()
    var editReview by rememberSaveable(movie.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var saving by remember(movie.id) { mutableStateOf(false) }
    var failed by remember(movie.id) { mutableStateOf(false) }
    val close = remember { FocusRequester() }
    val colors = MaterialTheme.colorScheme
    val space = if (compact) 16.dp else 24.dp
    var more by remember { mutableStateOf(false) }
    var history by rememberSaveable(movie.id) { mutableStateOf(false) }
    fun update(action: suspend () -> Unit) {
        if (saving) return
        saving = true
        failed = false
        scope.launch {
            try { action() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { failed = true }
            finally { saving = false }
        }
    }
    if (!compact) {
        DesktopMoviePage(movie, library, watches, onBack, onEdit,
            filteredOut, clearFilters, saving, failed,
            changeSeen = { seen -> if (seen != movie.watched) update { onSeen(seen) } },
            toggleFavorite = { update { onFavorite(!movie.favorite) } },
            review = { editReview = true })
    } else Column(Modifier.fillMaxWidth()) {
        Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp, bottom = 4.dp)
            .size(40.dp, 4.dp).background(colors.outlineVariant, CircleShape))
        LazyColumn(Modifier.weight(1f, fill = !compact).fillMaxWidth().testTag("movieDetails"),
            contentPadding = PaddingValues(start = space, end = space, top = if (compact) 4.dp else space, bottom = if (compact) 96.dp else 24.dp)) {
            item(key = "movieHeader") {
                val stackTitle = layoutFontScale > 1.25f
                val titleAndRating = @Composable { modifier: Modifier ->
                    Column(modifier.padding(top = 2.dp, end = 4.dp)) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(movie.title, Modifier.align(Alignment.CenterVertically).testTag("movieHeading").semantics { heading() },
                                style = MaterialTheme.typography.headlineLarge)
                            movie.year?.let {
                                Text(it.toString(), Modifier.align(Alignment.CenterVertically), style = MaterialTheme.typography.labelMedium,
                                    fontFamily = FontFamily.Monospace, color = colors.onSurfaceVariant)
                            }
                        }
                        val subtitle = edition?.let { cut ->
                            listOfNotNull(cut.name, cut.runtimeMinutes?.let {
                                stringResource(Res.string.duration_minutes, it.toString())
                            }).joinToString(" · ")
                        } ?: movie.details.originalTitle.takeUnless { it.equals(movie.title, true) || it.isBlank() }
                            ?: movie.details.genres.takeIf { it.isNotBlank() }
                        if (subtitle != null) {
                            Text(subtitle, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        }
                        val editRating = stringResource(Res.string.edit_rating)
                        FlowRow(Modifier.testTag("editRating").semantics { contentDescription = editRating }
                            .clickable { onEdit(Editor.Rating, null) }.padding(vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            movie.rating?.let {
                                Text(stringResource(Res.string.film_score), style = MaterialTheme.typography.labelMedium,
                                    fontFamily = FontFamily.Monospace)
                                Text(personalRatingScale.label(it), style = MaterialTheme.typography.labelMedium,
                                    fontFamily = FontFamily.Monospace)
                            }
                            Text(stringResource(if (movie.rating == null) Res.string.add_rating else Res.string.edit_label),
                                style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth()) {
                    MovieArt(movie, Modifier.width(80.dp))
                    Spacer(Modifier.width(if (compact) 12.dp else 16.dp))
                    if (stackTitle) Spacer(Modifier.weight(1f)) else titleAndRating(Modifier.weight(1f))
                    val moreLabel = stringResource(Res.string.film_more)
                    val backLabel = stringResource(Res.string.back_library)
                    val controlSize = if (compact) 40.dp else 32.dp
                    Box {
                        IconButton({ more = true }, Modifier.size(controlSize).testTag("movieMore")
                            .semantics { contentDescription = moreLabel }) { StitchIcon(Glyph.More, tint = colors.onSurfaceVariant) }
                        val search = LocalLibrarySearch.current
                        val showSearch = compact && LocalDesktopWindow.current == null && !LocalSearchPreview.current
                        DropdownMenu(more, { more = false }) {
                            if (showSearch && search != null) DropdownMenuItem(
                                text = { Text(stringResource(Res.string.library_search)) },
                                onClick = { more = false; search.show() },
                                leadingIcon = { StitchIcon(Glyph.Search) }, modifier = Modifier.testTag("detailSearch"),
                            )
                            DropdownMenuItem(text = { Text(stringResource(Res.string.edit_movie)) },
                                onClick = { more = false; onEdit(Editor.Metadata, null) },
                                leadingIcon = { StitchIcon(Glyph.Edit) }, modifier = Modifier.testTag("editMovie"))
                            DropdownMenuItem(
                                text = { Text(stringResource(if (movie.favorite) Res.string.favorite_remove else Res.string.favorite_add)) },
                                leadingIcon = { StitchIcon(Glyph.Heart) }, enabled = !saving,
                                modifier = Modifier.testTag("favorite"),
                                onClick = { more = false; update { onFavorite(!movie.favorite) } },
                            )
                        }
                    }
                    Spacer(Modifier.width(4.dp))
                    IconButton(onBack, Modifier.focusRequester(close).size(controlSize).testTag("movieBack")
                        .semantics { contentDescription = backLabel },
                        colors = IconButtonDefaults.iconButtonColors(
                            containerColor = if (compact) colors.surfaceContainerLow else colors.surfaceContainerLowest,
                            contentColor = colors.onSurfaceVariant,
                        )) { StitchIcon(Glyph.Close) }
                    LaunchedEffect(Unit) { close.requestFocus() }
                }
                if (stackTitle) titleAndRating(Modifier.fillMaxWidth())
                if (filteredOut) {
                    Text(stringResource(Res.string.filtered_out), Modifier.testTag("movieFilteredOut"), style = MaterialTheme.typography.bodyMedium)
                    TextButton(clearFilters) { Text(stringResource(Res.string.clear_filters)) }
                }
                if (watches.isEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    MovieStatusChoice(movie.watched, !saving, inDetails = true) { seen ->
                        if (seen != movie.watched) update { onSeen(seen) }
                    }
                }
                if (failed) Text(stringResource(Res.string.save_error),
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = colors.error)
                Spacer(Modifier.height(space))
                ExperienceCard(MediaKind.MOVIE, watches.size, latest, "logWatch") { onEdit(Editor.Watch, null) }
                Row(Modifier.fillMaxWidth().padding(top = if (compact) 8.dp else 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(Res.string.drawer_review), Modifier.weight(1f),
                        style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                    val label = stringResource(Res.string.drawer_edit_review)
                    TextButton({ editReview = true }, Modifier.heightIn(min = if (compact) 44.dp else 32.dp)
                        .testTag("editShortReview")
                        .semantics { contentDescription = label }, enabled = !saving,
                        contentPadding = PaddingValues(horizontal = 8.dp)) {
                        Text(stringResource(Res.string.edit_label), style = MaterialTheme.typography.labelMedium,
                            color = colors.onSurfaceVariant)
                    }
                }
                if (movie.details.review.isNotBlank()) Text(movie.details.review,
                    Modifier.testTag("filmReview").padding(bottom = 12.dp), style = MaterialTheme.typography.bodyMedium)
                HorizontalDivider()
                ExperienceHistory(MediaKind.MOVIE, watches.size, "movieHistory", history) { history = !history }
            }
            if (history && watches.isNotEmpty()) item(key = "movieViewings") {
                ViewingRows(movie, watches) { onEdit(Editor.Edit, it) }
            }
            item(key = "movieMetadata") {
                if (history && watches.isNotEmpty()) HorizontalDivider(Modifier.padding(top = space, bottom = 8.dp))
                MovieEditions(movie, library)
                TmdbRecord(MediaRef(MediaKind.MOVIE, movie.id))
                EntryMetadata(MediaKind.MOVIE, movie.id, movie.title)
                MovieSourceReview(movie.id)
            }
            val details = movie.details
            if (details.copy(review = "") != MovieInfo()) item(key = "movieFacts") {
                HorizontalDivider(Modifier.padding(vertical = 12.dp))
                Text(stringResource(Res.string.movie_about), Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleMedium)
                MovieFact(stringResource(Res.string.movie_original_title), details.originalTitle, "filmOriginalTitle")
                MovieFact(stringResource(Res.string.movie_premiere), details.premiereDate?.toString().orEmpty(), "filmPremiere")
                MovieFact(stringResource(Res.string.movie_genres), details.genres, "filmGenres")
                MovieFact(stringResource(Res.string.movie_directors), details.directors, "filmDirectors")
                MovieFact(stringResource(Res.string.movie_cast), details.cast, "filmCast")
                MovieFact(stringResource(Res.string.movie_synopsis), details.synopsis, "filmSynopsis")
            }
        }
    }
    if (editReview) {
        val before = rememberSaveable(movie.id) { movie.details.review }
        var draft by rememberSaveable(movie.id) { mutableStateOf(before) }
        val changed = before != movie.details.review
        EntryDialog(stringResource(Res.string.drawer_edit_review), dirty = draft != before,
            valid = !changed && draft != before, onDismiss = { editReview = false },
            onSave = {
                library.editMovie(movie.id, movie.title, movie.year, movie.details.copy(review = draft.trim()))
                editReview = false
            }, saveTag = "saveShortReview") {
            OutlinedTextField(draft, { draft = it }, Modifier.fillMaxWidth().testTag("shortReview"),
                minLines = 3, label = { Text(stringResource(Res.string.drawer_review)) })
            if (changed) Text(stringResource(Res.string.drawer_changed), color = colors.error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            else Text(stringResource(Res.string.movie_review_hint), style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun ViewingRows(movie: Movie, watches: List<Watch>, edit: (String) -> Unit) {
    var limit by rememberSaveable(movie.id) { mutableIntStateOf(3) }
    ShelfRows {
        watches.take(limit).forEachIndexed { index, watch ->
            key(watch.id) {
                if (index > 0) HorizontalDivider()
                val date = watch.date?.toString() ?: stringResource(Res.string.unknown_date)
                val edition = movie.editions.find { it.id == watch.editionId }?.details?.name
                val action = listOfNotNull(date, edition, stringResource(Res.string.edit_watch)).joinToString(" · ")
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp).testTag("movieWatch-" + watch.id)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(date, style = MaterialTheme.typography.labelLarge)
                            if (edition != null) Text(edition, Modifier.testTag("watchEdition-" + watch.id),
                                style = MaterialTheme.typography.bodySmall)
                        }
                        val tag = if (index == 0) "editWatch" else "editWatch-" + watch.id
                        TextButton({ edit(watch.id) }, Modifier.heightIn(min = 48.dp).testTag(tag)
                            .semantics { contentDescription = action }) {
                            Text(stringResource(Res.string.edit_label))
                        }
                    }
                    if (watch.note.isNotBlank()) Text(watch.note, Modifier.padding(bottom = 8.dp),
                        style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        if (limit < watches.size) TextButton({ limit += 20 }, Modifier.testTag("movieMoreHistory")) {
            Text(stringResource(Res.string.record_more))
        }
    }
}

@Composable
private fun MovieFact(label: String, value: String, tag: String) {
    if (value.isBlank()) return
    Column(Modifier.fillMaxWidth().padding(top = 12.dp).testTag(tag).semantics(mergeDescendants = true) {}) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
internal fun MovieDetailRow(
    label: String, value: String, tag: String, expanded: Boolean = false,
    enabled: Boolean = true, onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().heightIn(min = if (LocalShellCompact.current) 44.dp else 36.dp)
        .testTag(tag).clickable(enabled = enabled, onClick = onClick), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace,
            color = colors.onSurfaceVariant)
        if (enabled) StitchIcon(Glyph.ChevronRight, Modifier.size(18.dp).rotate(if (expanded) 90f else 0f), colors.onSurfaceVariant)
    }
}
