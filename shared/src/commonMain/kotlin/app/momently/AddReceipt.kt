package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

internal val LocalAddReceipt = staticCompositionLocalOf<AddReceipt?> { null }

internal class AddReceipt {
    var latest by mutableStateOf<MediaRef?>(null)
        private set
    fun added(ref: MediaRef) { latest = ref }
    fun clear(ref: MediaRef) { if (latest == ref) latest = null }
}

private data class AddedItem(val title: String, val value: Any)

private fun MediaLibrary.item(ref: MediaRef): Flow<AddedItem?> = when (ref.kind) {
    MediaKind.MOVIE -> movies.entries.map { list -> list.find { it.id == ref.id }?.let { AddedItem(it.title, it) } }
    MediaKind.GAME -> games.games.map { list -> list.find { it.id == ref.id }?.let { AddedItem(it.details.title, it) } }
    MediaKind.SERIES -> series.entries.map { list -> list.find { it.id == ref.id }?.let { AddedItem(it.details.title, it) } }
    MediaKind.MUSIC -> music.songs.map { list -> list.find { it.id == ref.id }?.let { AddedItem(it.details.title, it) } }
}

@Composable
internal fun AddNotice(library: MediaLibrary, receipt: AddReceipt, modifier: Modifier, view: (MediaRef) -> Unit) {
    val ref = receipt.latest ?: return
    val original by key(ref) {
        produceState<AddedItem?>(null) {
            library.item(ref).distinctUntilChanged().catch { receipt.clear(ref) }.collect {
                if (it == null || value != null && it != value) receipt.clear(ref) else value = it
            }
        }
    }
    val item = original ?: return
    var undoing by remember(ref) { mutableStateOf(false) }
    var failed by remember(ref) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(ref, undoing) {
        if (!undoing) { delay(6000); receipt.clear(ref) }
    }
    Snackbar(modifier.padding(12.dp).widthIn(max = 520.dp).semantics { liveRegion = LiveRegionMode.Polite },
        action = {
            Row {
                TextButton({ receipt.clear(ref); view(ref) }, enabled = !undoing) {
                    Text(stringResource(Res.string.add_view), color = MaterialTheme.colorScheme.inversePrimary)
                }
                TextButton({
                    if (!undoing) {
                        undoing = true
                        scope.launch {
                            try {
                                if (library.item(ref).first() == item) library.management.trash(setOf(ref))
                                receipt.clear(ref)
                            } catch (c: CancellationException) { throw c }
                            catch (_: Exception) { failed = true; undoing = false }
                        }
                    }
                }, Modifier.testTag("undoAdd"), enabled = !undoing) {
                    Text(stringResource(Res.string.manage_undo), color = MaterialTheme.colorScheme.inversePrimary)
                }
            }
        }) {
        Text(if (failed) stringResource(Res.string.save_error) else stringResource(Res.string.add_saved, item.title))
    }
}
