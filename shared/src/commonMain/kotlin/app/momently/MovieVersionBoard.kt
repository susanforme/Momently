package app.momently

import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun MovieVersionBoard(
    movie: Movie, library: MovieLibrary, close: () -> Unit, edit: (MovieEdition?) -> Unit,
) {
    val store = LocalSources.current.store
    val ref = MediaRef(MediaKind.MOVIE, movie.id)
    var failed by remember(store, ref) { mutableStateOf(false) }
    val links by remember(store, ref) {
        store.links(ref).catch { failed = true; emit(emptyList()) }
    }.collectAsState(null)
    val source = links?.firstOrNull { it.provider == ProviderId.TMDB }
    val servers = LocalMovieSources.current
    val profiles = servers?.let { remember(it) { it.profiles }.collectAsState(emptyList()).value }.orEmpty()
    val watches = remember(movie.watches) { movie.watches.groupBy { it.editionId } }
    var busy by remember { mutableStateOf(false) }
    val compact = LocalShellCompact.current
    val title = stringResource(Res.string.board_movie, movie.title)
    val back = { if (!busy) close() }
    Dialog(onDismissRequest = back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.widthIn(max = 1024.dp).fillMaxWidth().fillMaxHeight(if (compact) 1f else .92f)
            .testTag("movieVersionBoard").semantics { paneTitle = title }, shape = BoardShape,
            color = MaterialTheme.colorScheme.surfaceContainerLowest) {
            Column {
                BoardHeader(title, "versionsBack", back) {
                    StitchButton({ edit(null) }, Modifier.then(if (compact || layoutFontScale > 1f) Modifier else Modifier.height(32.dp))
                        .testTag("addEdition"), enabled = !busy, shape = PanelShape,
                        contentPadding = PaddingValues(horizontal = 12.dp)) {
                        StitchIcon(Glyph.Plus, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(Res.string.board_movie_add), style = MaterialTheme.typography.labelMedium)
                    }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(if (compact) 16.dp else 24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow, MovieCorner)
                        .padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        MediaArtwork(ref, movie.title, Modifier.size(48.dp, 64.dp).clip(MaterialTheme.shapes.small))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            val detail = listOfNotNull(movie.details.originalTitle.ifBlank { source?.screen?.original.orEmpty() }
                                .takeIf { it.isNotBlank() && it != movie.title }, movie.year?.toString())
                            Text(listOf(movie.title, detail.joinToString(" · ")).filter(String::isNotBlank).joinToString(" · "),
                                style = MaterialTheme.typography.titleMedium)
                            Text(movie.rating?.let { stringResource(Res.string.board_movie_rating,
                                personalRatingScale.label(it, decimal = true)) } ?: stringResource(Res.string.shelf_unrated),
                                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                        }
                        if (source != null) Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerLowest,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                            Text("TMDB #" + source.externalId, Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace)
                        }
                    }
                    Box(Modifier.padding(top = 8.dp)) { BoardHeading(stringResource(Res.string.board_cuts, movie.editions.size)) }
                    if (movie.editions.isEmpty()) Text(stringResource(Res.string.board_no_cuts))
                    else BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val columns = if (!compact && maxWidth >= 660.dp * layoutFontScale) 2 else 1
                        val width = if (columns == 1) maxWidth else (maxWidth - 12.dp) / 2
                        FlowRow(Modifier.fillMaxWidth(), maxItemsInEachRow = columns,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            for (cut in movie.editions) {
                                val plays = watches[cut.id].orEmpty()
                                val binding = cut.details.binding
                                val profile = binding?.let { link -> profiles.find { it.id == link.profileId } }
                                val server = if (binding == null) null else profile?.name ?: stringResource(Res.string.sources_failed)
                                Surface(Modifier.width(width).testTag("version-" + cut.id),
                                    shape = MovieCorner, color = MaterialTheme.colorScheme.surfaceContainerLowest,
                                    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                                    Row(Modifier.fillMaxWidth().padding(if (compact) 12.dp else 16.dp),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text(cut.details.name, style = MaterialTheme.typography.titleMedium)
                                            Text(listOfNotNull(
                                                cut.details.runtimeMinutes?.let { stringResource(Res.string.duration_minutes, it.toString()) },
                                                stringResource(Res.string.film_watch_count, plays.size),
                                                plays.mapNotNull { it.date }.maxOrNull()?.toString(),
                                            ).joinToString(" · "), style = MaterialTheme.typography.labelMedium,
                                                fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            val refs = listOfNotNull(server, cut.details.fileRef)
                                            if (refs.isNotEmpty()) Text(refs.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        StitchTextButton({ edit(cut) }, Modifier.testTag("editEdition-" + cut.id), enabled = !busy) {
                                            Text(stringResource(Res.string.edit_label))
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Text(stringResource(Res.string.edition_shared), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    BoardHeading(stringResource(Res.string.board_movie_diff))
                    when {
                        failed -> Text(stringResource(Res.string.sources_failed), color = MaterialTheme.colorScheme.error)
                        links == null -> BusyBar(Modifier.fillMaxWidth())
                        source == null -> Text(stringResource(Res.string.board_movie_no_link))
                        else -> MovieSourceChanges(movie, source, library, busy) { busy = it }
                    }
                }
            }
        }
    }
}

private data class MovieField(
    val key: String, val label: StringResource, val local: String, val incoming: String,
    val apply: (MovieInfo) -> MovieInfo,
)

private fun Movie.differences(source: MetadataCandidate): List<MovieField> = buildList {
    val screen = source.screen
    add(MovieField("title", Res.string.movie_title, title, source.title) { it })
    add(MovieField("original", Res.string.movie_original_title, details.originalTitle, screen?.original.orEmpty()) {
        it.copy(originalTitle = screen?.original.orEmpty())
    })
    val day = screen?.date?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    if (day != null && day.year in 1..9999) {
        val local = details.premiereDate?.toString() ?: year?.takeUnless { it == day.year }?.toString().orEmpty()
        add(MovieField("date", Res.string.movie_premiere, local, day.toString()) { it.copy(premiereDate = day) })
    }
    add(MovieField("genres", Res.string.movie_genres, details.genres, screen?.genres.orEmpty()) {
        it.copy(genres = screen?.genres.orEmpty())
    })
    add(MovieField("directors", Res.string.movie_directors, details.directors, screen?.creators.orEmpty()) {
        it.copy(directors = screen?.creators.orEmpty())
    })
    add(MovieField("cast", Res.string.movie_cast, details.cast, screen?.cast.orEmpty()) { it.copy(cast = screen?.cast.orEmpty()) })
    add(MovieField("synopsis", Res.string.movie_synopsis, details.synopsis, source.description) {
        it.copy(synopsis = source.description)
    })
}.filter { it.incoming.isNotBlank() && it.incoming.trim() != it.local.trim() }

@Composable
private fun MovieSourceChanges(
    movie: Movie, source: MetadataCandidate, library: MovieLibrary, busy: Boolean, setBusy: (Boolean) -> Unit,
) {
    val fields = remember(movie.title, movie.year, movie.details, source) { movie.differences(source) }
    var selected by remember(fields) { mutableStateOf(fields.filter { it.local.isBlank() }.map { it.key }.toSet()) }
    var dismissed by remember(fields) { mutableStateOf(false) }
    var error by remember(fields) { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val store = LocalSources.current.store
    if (saved) Text(stringResource(Res.string.board_movie_saved), Modifier.testTag("versionUpdated")
        .semantics { liveRegion = LiveRegionMode.Polite })
    when {
        fields.isEmpty() -> Text(stringResource(Res.string.board_movie_same))
        dismissed -> StitchTextButton({ dismissed = false }) { Text(stringResource(Res.string.board_movie_reopen)) }
        else -> {
            Text(stringResource(Res.string.board_movie_rules), style = MaterialTheme.typography.bodyMedium)
            BoardCard(Modifier.fillMaxWidth(), shape = PanelShape) {
                fields.forEachIndexed { index, field ->
                    if (index > 0) HorizontalDivider()
                    val editable = field.local.isBlank()
                    val checked = field.key in selected
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("versionField-" + field.key)
                        .toggleable(checked, enabled = editable && !busy, role = Role.Checkbox) {
                            selected = if (it) selected + field.key else selected - field.key
                        }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StitchCheckbox(checked, null, enabled = editable && !busy)
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(field.label), style = MaterialTheme.typography.titleSmall)
                            if (!editable) Text(field.local, style = MaterialTheme.typography.bodyMedium)
                            Text("TMDB · " + field.incoming, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall)
                        }
                        BoardLabel(stringResource(if (editable) Res.string.board_movie_update else Res.string.board_movie_protected))
                    }
                }
            }
            if (error) Text(stringResource(Res.string.save_error), color = MaterialTheme.colorScheme.error)
            if (busy) BusyBar(Modifier.fillMaxWidth())
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                StitchOutlinedButton({ dismissed = true }, Modifier.testTag("versionIgnore"), enabled = !busy, shape = PanelShape) {
                    Text(stringResource(Res.string.board_movie_ignore))
                }
                StitchButton({
                    if (!busy) {
                        val updates = fields.filter { it.local.isBlank() && it.key in selected }
                        error = false
                        setBusy(true)
                        scope.launch {
                            try {
                                val current = library.entries.first().single { it.id == movie.id }
                                check(current.details == movie.details && current.title == movie.title && current.year == movie.year)
                                check(source in store.links(MediaRef(MediaKind.MOVIE, movie.id)).first())
                                library.editMovie(movie.id, movie.title, movie.year,
                                    updates.fold(movie.details) { info, field -> field.apply(info) })
                                saved = true
                            } catch (cancelled: CancellationException) { throw cancelled }
                            catch (_: Exception) { error = true }
                            finally { setBusy(false) }
                        }
                    }
                }, Modifier.testTag("versionApply"), enabled = selected.isNotEmpty() && !busy, shape = PanelShape) {
                    Text(stringResource(Res.string.board_movie_apply))
                }
            }
        }
    }
}
