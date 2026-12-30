package app.momently

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import org.jetbrains.compose.resources.stringResource

internal data class LogTarget(val ref: MediaRef, val event: String? = null)

@Composable
internal fun LogPicker(library: MediaLibrary, initial: MediaKind?, cancel: () -> Unit, choose: (LogTarget) -> Unit) {
    var kind by remember { mutableStateOf(initial ?: MediaKind.MOVIE) }
    var text by remember { mutableStateOf("") }
    Dialog(onDismissRequest = cancel) {
        Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerLowest) {
            Column(Modifier.widthIn(max = 460.dp).heightIn(max = 560.dp).imePadding().padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(Res.string.log_pick), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    ShellButton(Glyph.Close, stringResource(Res.string.cancel_label), "cancelLogPicker", cancel)
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (category in logCategories) {
                        SearchPill(category.label(), "logPick-$category", category == kind) { kind = category }
                    }
                }
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().testTag("logQuery"),
                    singleLine = true, shape = PanelShape,
                    placeholder = { Text(stringResource(Res.string.library_search)) },
                    leadingIcon = { StitchIcon(Glyph.Search) })
                Spacer(Modifier.height(8.dp))
                key(library, kind, text.trim()) {
                    SearchResults(library, text.trim(), SearchFilter(kinds = setOf(kind), tracksOnly = kind == MediaKind.MUSIC), setOf(kind),
                        open = { choose(LogTarget(MediaRef(it.kind, it.id))) },
                        picker = true,
                    )
                }
            }
        }
    }
}

internal val logCategories = listOf(MediaKind.MOVIE, MediaKind.SERIES, MediaKind.GAME, MediaKind.MUSIC)

// Snapshot the target once. A refresh must not retarget a draft to another occurrence.
private suspend fun logEditor(
    library: MediaLibrary, target: LogTarget, close: () -> Unit,
): @Composable () -> Unit {
    val id = target.ref.id
    val event = target.event
    return when (target.ref.kind) {
        MediaKind.MOVIE -> {
            val movies = library.movies.entries.first()
            val movie = movies.single { it.id == id }
            require(event == null || movie.watches.any { it.id == event })
            val mode = if (event == null) Editor.Watch else Editor.Edit
            (@Composable { MovieEditor(library.movies, movies, mode, movie, event, close) { close() } })
        }
        MediaKind.GAME -> {
            val game = library.games.games.first().single { it.id == id }
            val original = event?.let { game.sessions.single { row -> row.id == it } }
            (@Composable { SessionEditor(library.games, game, original, close) })
        }
        MediaKind.MUSIC -> {
            val song = library.music.songs.first().single { it.id == id }
            val original = event?.let { song.listens.single { row -> row.id == it } }
            (@Composable { MusicListenDialog(library.music, song, original, close) })
        }
        MediaKind.SERIES -> {
            val show = library.series.entries.first().single { it.id == id }
            val regular = show.seasons.filter { it.number > 0 }
            val season = if (event != null) show.seasons.single { season ->
                season.episodes.any { ep -> ep.watches.any { it.id == event } }
            } else regular.firstOrNull { it.nextUnwatched != null || it.episodes.any { ep -> ep.progressMinutes > 0 } }
                ?: regular.lastOrNull()
            val episode = if (event == null) season?.episodes?.firstOrNull { it.progressMinutes > 0 }
                else requireNotNull(season).episodes.single { ep -> ep.watches.any { it.id == event } }
            val original = event?.let { requireNotNull(episode).watches.single { row -> row.id == it } }
            val last = season?.episodes?.lastOrNull()?.number ?: 0
            val number = episode?.number ?: season?.nextUnwatched ?: if (last == Int.MAX_VALUE) last else last + 1
            (@Composable { EpisodeEditor(library.series, show, season?.number ?: 1, number, original, close) })
        }
    }
}

@Composable
internal fun ActivityEditor(library: MediaLibrary, target: LogTarget, close: () -> Unit) {
    var editor by remember(library, target) { mutableStateOf<(@Composable () -> Unit)?>(null) }
    var failed by remember(library, target) { mutableStateOf(false) }
    LaunchedEffect(library, target) {
        try {
            editor = logEditor(library, target, close)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
    }
    val ready = editor
    when {
        ready != null -> ready()
        failed -> AlertDialog(onDismissRequest = close, text = { Text(stringResource(Res.string.log_missing)) },
            confirmButton = { TextButton(close) { Text(stringResource(Res.string.shell_back)) } })
        else -> Dialog(onDismissRequest = close) { BusySpinner() }
    }
}
