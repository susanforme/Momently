package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.momently.media.ArtworkUsage
import app.momently.media.EnrichmentStore
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun ArtworkSettings(store: EnrichmentStore) {
    var usage by remember(store) { mutableStateOf<ArtworkUsage?>(null) }
    var revision by remember(store) { mutableIntStateOf(0) }
    var confirm by remember { mutableStateOf(false) }
    var clear by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf<StringResource?>(null) }
    LaunchedEffect(store, revision) {
        busy = true
        message = null
        try {
            if (clear) {
                store.clearCache()
                message = Res.string.metadata_cleared
            }
            usage = store.artworkUsage()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            usage = null
            message = Res.string.art_failed
        } finally {
            clear = false
            busy = false
        }
    }
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(Gap)) {
        usage?.let {
            StorageRow(Res.string.art_originals, it.originals)
            StorageRow(Res.string.art_downloads, it.downloads)
            StorageRow(Res.string.art_thumbnails, it.thumbnails)
            if (it.cleanupPending) Text(stringResource(Res.string.art_cleanup_pending), color = MaterialTheme.colorScheme.error)
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        message?.let {
            Text(stringResource(it), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = if (it == Res.string.art_failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
            TextButton({ revision++ }, enabled = !busy) { Text(stringResource(Res.string.art_refresh)) }
            OutlinedButton({ confirm = true }, Modifier.testTag("settingsClearCache"),
                enabled = !busy && usage?.let { it.cleanupPending || it.downloads + it.thumbnails > 0 } != false) {
                Text(stringResource(Res.string.metadata_clear))
            }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(stringResource(Res.string.metadata_clear)) },
        text = { Text(stringResource(Res.string.metadata_clear_prompt)) },
        confirmButton = {
            TextButton({
                confirm = false
                clear = true
                revision++
            }, Modifier.testTag("settingsClearConfirm")) { Text(stringResource(Res.string.metadata_clear)) }
        },
        dismissButton = {
            TextButton({ confirm = false }, Modifier.testTag("settingsClearCancel")) {
                Text(stringResource(Res.string.cancel_label))
            }
        },
    )
}

@Composable
private fun StorageRow(label: StringResource, bytes: Long) {
    val size = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "${bytes / 1024} KiB"
        else -> {
            val tenths = bytes * 10 / (1024 * 1024)
            "${tenths / 10}.${tenths % 10} MiB"
        }
    }
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(size, style = MaterialTheme.typography.labelLarge)
    }
}
