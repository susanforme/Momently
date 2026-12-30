package app.momently

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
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
    val close = remember { FocusRequester() }
    val colors = MaterialTheme.colorScheme
    val space = if (compact) 16.dp else 24.dp
    var more by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf(false) }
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
    Column(Modifier.fillMaxSize()) {
        if (compact) Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp, bottom = 4.dp)
            .size(40.dp, 4.dp).background(colors.outlineVariant, CircleShape))
        LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("movieDetails"),
            contentPadding = PaddingValues(start = space, end = space, top = if (compact) 4.dp else space, bottom = if (compact) 96.dp else 24.dp)) {
            item {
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
                        val subtitle = movie.details.originalTitle.takeUnless { it.equals(movie.title, true) || it.isBlank() }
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
                                Text(stringResource(Res.string.film_score), style = MaterialTheme.typography.labelMedium)
                                Text(ratingText(it) + " / 10", style = MaterialTheme.typography.labelMedium,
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
                    CompactDetailSearch()
                    val moreLabel = stringResource(Res.string.film_more)
                    val backLabel = stringResource(Res.string.back_library)
                    val controlSize = if (compact) 40.dp else 32.dp
                    Box {
                        IconButton({ more = true }, Modifier.size(controlSize).testTag("movieMore")
                            .semantics { contentDescription = moreLabel }) { StitchIcon(Glyph.More, tint = colors.onSurfaceVariant) }
                        DropdownMenu(more, { more = false }) {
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
                Spacer(Modifier.height(space))
                Surface(shape = RoundedCornerShape(16.dp), color = colors.surfaceContainerLow) {
                    FlowRow(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            when {
                                watches.isEmpty() && movie.watched -> stringResource(Res.string.seen_no_history)
                                watches.isEmpty() -> stringResource(Res.string.no_viewings)
                                latest == null -> stringResource(Res.string.watch_date_unknown)
                                else -> stringResource(Res.string.last_viewing) + " · " + CollectionDate(latest)
                            },
                            Modifier.align(Alignment.CenterVertically).padding(end = 8.dp),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Button({ onEdit(Editor.Watch, null) },
                            Modifier.heightIn(min = if (compact) 40.dp else 36.dp).testTag("logWatch"), shape = MovieCorner,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
                            Text(stringResource(if (!movie.watched) Res.string.first_viewing else Res.string.rewatch),
                                style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
                if (watches.isEmpty()) {
                    FilterChip(
                        selected = movie.watched,
                        onClick = { update { onSeen(!movie.watched) } },
                        enabled = !saving,
                        modifier = Modifier.testTag("movieSeen"),
                        label = { Text(stringResource(if (movie.watched) Res.string.movie_mark_later else Res.string.movie_mark_seen)) },
                    )
                }
                if (failed) Text(stringResource(Res.string.save_error),
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = colors.error)
                MovieEditions(movie, library)
                TmdbRecord(MediaRef(MediaKind.MOVIE, movie.id))
                if (movie.details.review.isNotBlank()) {
                    MovieFact(stringResource(Res.string.movie_review), movie.details.review, "filmReview")
                }
                watches.firstOrNull()?.let { watch ->
                    Row(Modifier.fillMaxWidth().padding(top = space - 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(Res.string.film_review), Modifier.weight(1f),
                            style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                        Text(stringResource(Res.string.edit_label), Modifier.testTag("editWatch")
                            .clickable { onEdit(Editor.Edit, watch.id) }.padding(vertical = 8.dp),
                            style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                    }
                    Text(watch.note.ifBlank { stringResource(Res.string.film_no_review) },
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (watch.note.isBlank()) colors.onSurfaceVariant else colors.onSurface)
                }
                HorizontalDivider(Modifier.padding(top = space, bottom = 8.dp))
                MovieDetailRow(stringResource(Res.string.history_label), stringResource(Res.string.film_watch_count, watches.size),
                    "movieHistory", expanded = history, enabled = watches.isNotEmpty()) { history = !history }
            }
            if (history) items(watches, key = { it.id }) { watch ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StitchIcon(Glyph.Calendar, Modifier.size(16.dp), colors.onSurfaceVariant)
                    Spacer(Modifier.width(8.dp))
                    Text(watch.date?.toString() ?: stringResource(Res.string.unknown_date), Modifier.weight(1f),
                        style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                    TextButton({ onEdit(Editor.Edit, watch.id) }, Modifier.testTag("editWatch-" + watch.id)) {
                        Text(stringResource(Res.string.edit_label))
                    }
                }
                if (movie.editions.isNotEmpty()) {
                    WatchEdition(movie, watch, !saving) { edition -> update { library.assignEdition(watch.id, edition) } }
                }
                if (watch.note.isNotBlank()) Text(watch.note, Modifier.padding(bottom = 12.dp), style = MaterialTheme.typography.bodyMedium)
                HorizontalDivider()
            }
            item {
                EntryMetadata(MediaKind.MOVIE, movie.id, movie.title)
                MovieSourceReview(movie.id)
                MovieResume(movie.positionTicks, !saving, onPosition)
            }
            val details = movie.details
            if (details.copy(review = "") != MovieInfo()) item {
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

@Composable
internal fun MovieResume(ticks: Long, enabled: Boolean, save: suspend (Long) -> Unit, tag: String = "movieResume") {
    val seconds = ticks / 10_000_000L
    val display = (seconds / 60).toString() + ":" + (seconds % 60).toString().padStart(2, '0')
    var editing by rememberSaveable(ticks) { mutableStateOf(false) }
    MovieDetailRow(stringResource(Res.string.movie_resume), display, tag, enabled = enabled) { editing = true }
    if (!editing) return
    var minutes by rememberSaveable { mutableStateOf((seconds / 60).toString()) }
    var remainder by rememberSaveable { mutableStateOf((seconds % 60).toString()) }
    val minute = minutes.toLongOrNull()
    val second = remainder.toLongOrNull()
    val target = if (minute != null && second != null && second in 0..59) minute * 60 + second else null
    EntryDialog(
        title = stringResource(Res.string.movie_resume),
        dirty = minutes != (seconds / 60).toString() || remainder != (seconds % 60).toString(),
        valid = enabled && target != null && target != seconds,
        onDismiss = { editing = false },
        onSave = { save(checkNotNull(target) * 10_000_000L) },
        saveTag = "saveResume",
    ) {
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
    }
}
