package app.momently

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.momently.media.Movie
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun MovieDetails(
    movie: Movie,
    library: app.momently.media.MovieLibrary,
    onBack: () -> Unit,
    filteredOut: Boolean,
    clearFilters: () -> Unit,
    onSeen: suspend (Boolean) -> Unit,
    onFavorite: suspend (Boolean) -> Unit,
    onEdit: (Editor, String?) -> Unit,
) {
    val watches = remember(movie.watches) { movie.watches.sortedByDescending { it.date } }
    var editReview by rememberSaveable(movie.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var saving by remember(movie.id) { mutableStateOf(false) }
    var failed by remember(movie.id) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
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
    MovieDetailPage(movie, library, watches, onBack, onEdit,
        filteredOut, clearFilters, saving, failed,
        changeSeen = { seen -> if (seen != movie.watched) update { onSeen(seen) } },
        toggleFavorite = { update { onFavorite(!movie.favorite) } },
        review = { editReview = true })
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
            StitchTextField(draft, { draft = it }, Modifier.fillMaxWidth().testTag("shortReview"),
                minLines = 3, label = { Text(stringResource(Res.string.drawer_review)) })
            if (changed) Text(stringResource(Res.string.drawer_changed), color = colors.error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            else Text(stringResource(Res.string.movie_review_hint), style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant)
        }
    }
}

@Composable
internal fun MovieDetailRow(
    label: String, value: String, tag: String, onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().heightIn(min = if (LocalShellCompact.current) 48.dp else 36.dp)
        .testTag(tag).clickable(role = Role.Button, onClick = onClick), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace,
            color = colors.onSurfaceVariant)
        StitchIcon(Glyph.ChevronRight, Modifier.size(18.dp), colors.onSurfaceVariant)
    }
}
