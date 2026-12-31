package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.momently.data.coverBatch
import app.momently.media.ArtworkUsage
import app.momently.media.EnrichmentStore
import app.momently.media.UnavailableOriginal
import app.momently.media.screenshots
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private enum class StorageAction { Refresh, Verify, Clear }

@Composable
internal fun ArtworkSettings(store: EnrichmentStore, summary: Boolean = false) {
    var usage by remember(store) { mutableStateOf<ArtworkUsage?>(null) }
    var revision by remember(store) { mutableIntStateOf(0) }
    var action by remember(store) { mutableStateOf(StorageAction.Refresh) }
    var confirm by remember { mutableStateOf(false) }
    var review by remember(store) { mutableStateOf(false) }
    var busy by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf<StringResource?>(null) }
    fun request(next: StorageAction) {
        if (busy) return
        action = next
        busy = true
        revision++
    }
    LaunchedEffect(store, revision) {
        message = null
        try {
            if (action == StorageAction.Clear) store.clearCache()
            val report = store.artworkUsage(verifyOriginals = action == StorageAction.Verify)
            usage = report
            if (action == StorageAction.Verify) {
                if (report.unavailable.isEmpty()) message = Res.string.art_verified else review = true
            } else if (action == StorageAction.Clear) {
                message = Res.string.metadata_cleared
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            usage = null
            message = Res.string.art_failed
        } finally {
            busy = false
        }
    }
    val canClear = !busy && usage?.let { it.cleanupPending || it.downloads + it.thumbnails > 0 } != false
    if (summary) {
        val bytes = usage?.let { artworkSize(it.downloads + it.thumbnails) }
        if (LocalShellCompact.current) {
            SettingsEntry(stringResource(Res.string.maintenance_cache_mobile), "settingsClearCache", bytes,
                enabled = canClear) { confirm = true }
        } else {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(stringResource(Res.string.maintenance_cache), Modifier.weight(1f),
                    style = MaterialTheme.typography.labelLarge)
                if (bytes != null) Text(bytes, style = MaterialTheme.typography.labelMedium)
                SettingsAction(stringResource(Res.string.metadata_clear), "settingsClearCache", enabled = canClear) {
                    confirm = true
                }
            }
        }
        message?.let {
            Text(stringResource(it), Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                .semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodySmall)
        }
    } else Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(Gap)) {
        usage?.let {
            StorageRow(Res.string.art_originals, it.originals)
            StorageRow(Res.string.art_downloads, it.downloads)
            StorageRow(Res.string.art_thumbnails, it.thumbnails)
            if (it.cleanupPending) Text(stringResource(Res.string.art_cleanup_pending), color = MaterialTheme.colorScheme.error)
            if (it.unavailable.isNotEmpty()) {
                StitchTextButton({ review = true }, enabled = !busy, modifier = Modifier.testTag("reviewOriginals")) {
                    Text(stringResource(Res.string.art_review_originals, it.unavailable.size),
                        color = MaterialTheme.colorScheme.error)
                }
                if (review) UnavailableOriginals(it.unavailable) { review = false }
            }
        }
        if (busy) BusyBar(Modifier.fillMaxWidth())
        message?.let {
            Text(stringResource(it), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = if (it == Res.string.art_failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
            store.coverBatch?.let { batch ->
                LibraryMatchAction(enabled = !busy) { request(StorageAction.Refresh) }
                var open by remember(batch) { mutableStateOf(false) }
                StitchTextButton({ open = true }, Modifier.testTag("openCoverReview").gameToolLauncher(), enabled = !busy) {
                    Text(stringResource(Res.string.fill_covers))
                }
                if (open) CoverBatchReview(batch, LocalSources.current.service) {
                    open = false
                    request(StorageAction.Refresh)
                }
            }
            store.screenshots?.let { library ->
                var open by remember(library) { mutableStateOf(false) }
                StitchTextButton({ open = true }, Modifier.testTag("openShotGallery").gameToolLauncher(), enabled = !busy) {
                    Text(stringResource(Res.string.shot_gallery))
                }
                if (open) ScreenshotGallery(library, LocalSources.current.files) {
                    open = false
                    request(StorageAction.Refresh)
                }
            }
            StitchTextButton({ request(StorageAction.Refresh) }, Modifier.testTag("refreshArtwork"), enabled = !busy) {
                Text(stringResource(Res.string.art_refresh))
            }
            StitchTextButton({ request(StorageAction.Verify) }, Modifier.testTag("checkOriginals"), enabled = !busy) {
                Text(stringResource(Res.string.art_verify))
            }
            StitchOutlinedButton({ confirm = true }, Modifier.testTag("settingsClearCache"),
                enabled = canClear) {
                Text(stringResource(Res.string.metadata_clear))
            }
        }
    }
    if (confirm) StitchAlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(stringResource(Res.string.metadata_clear)) },
        text = { Text(stringResource(Res.string.metadata_clear_prompt)) },
        confirmButton = {
            StitchTextButton({
                confirm = false
                request(StorageAction.Clear)
            }, Modifier.testTag("settingsClearConfirm")) { Text(stringResource(Res.string.metadata_clear)) }
        },
        dismissButton = {
            StitchTextButton({ confirm = false }, Modifier.testTag("settingsClearCancel")) {
                Text(stringResource(Res.string.cancel_label))
            }
        },
    )
}

@Composable
private fun UnavailableOriginals(rows: List<UnavailableOriginal>, dismiss: () -> Unit) {
    StitchAlertDialog(
        scrollBody = false,
        onDismissRequest = dismiss,
        title = {
            Text(stringResource(Res.string.art_unavailable_count, rows.size), Modifier.semantics { heading() })
        },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp).testTag("unavailableOriginals"),
                verticalArrangement = Arrangement.spacedBy(Gap)) {
                item { Text(stringResource(Res.string.art_repair_steps)) }
                if (rows.any { it.trashed }) item { Text(stringResource(Res.string.art_restore_first)) }
                items(rows) { row ->
                    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
                        HorizontalDivider()
                        Text(row.title, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall)
                        Text(listOfNotNull(
                            row.ref.kind.label(), stringResource(row.role.labelResource),
                            if (row.trashed) stringResource(Res.string.manage_trash) else null,
                        ).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = {
            StitchTextButton(dismiss, Modifier.testTag("closeOriginals")) { Text(stringResource(Res.string.metadata_close)) }
        },
    )
}

private fun artworkSize(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "${bytes / 1024} KiB"
        else -> {
            val tenths = bytes * 10 / (1024 * 1024)
            "${tenths / 10}.${tenths % 10} MiB"
        }
    }

@Composable
private fun StorageRow(label: StringResource, bytes: Long) {
    val size = artworkSize(bytes)
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(size, style = MaterialTheme.typography.labelLarge)
    }
}
