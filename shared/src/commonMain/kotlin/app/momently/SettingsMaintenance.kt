package app.momently

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.momently.media.EnrichmentStore
import app.momently.media.LibraryManagement
import app.momently.media.MediaRef
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun SettingsMaintenance(
    compact: Boolean, store: EnrichmentStore, management: LibraryManagement?, openManagement: () -> Unit,
) {
    var details by remember(store) { mutableStateOf(false) }
    SettingsSection(Res.string.maintenance_title, action = {
        StitchTextButton({ details = !details }, Modifier.testTag("maintenanceArtwork")) {
            Text(stringResource(if (details) Res.string.metadata_close else Res.string.stitch_settings_storage))
        }
    }) {
        ArtworkSettings(store, summary = !details)
        if (management != null) {
            HorizontalDivider()
            ArchiveReset(compact, management, openManagement)
        }
    }
}

@Composable
private fun ArchiveReset(compact: Boolean, library: LibraryManagement, openManagement: () -> Unit) {
    val scope = rememberCoroutineScope()
    var preview by remember(library) { mutableStateOf<Set<MediaRef>?>(null) }
    var undo by remember(library) { mutableStateOf<Set<MediaRef>?>(null) }
    var busy by remember(library) { mutableStateOf(false) }
    var error by remember(library) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    fun runAction(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = false
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                preview = null
                error = true
            } finally {
                busy = false
            }
        }
    }
    // A reset moves only the reviewed live entries to Trash. Never delete a database or remote files.
    fun start() = runAction {
        preview = library.entries.first().filterNot { it.trashed }.mapTo(mutableSetOf()) { it.ref }
    }
    val modifier = if (compact) Modifier.testTag("archiveReset")
        .clickable(enabled = !busy, role = Role.Button, onClick = ::start) else Modifier
    Row(modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = if (compact) 14.dp else 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(Res.string.maintenance_reset), Modifier.weight(1f),
            style = MaterialTheme.typography.labelLarge, color = colors.error)
        if (compact) StitchIcon(Glyph.Trash, Modifier.size(18.dp), colors.error)
        else StitchOutlinedButton(::start, Modifier.testTag("archiveReset"), enabled = !busy, shape = PanelShape) {
            Text(stringResource(Res.string.maintenance_action), color = colors.error)
        }
    }
    if (error) Text(stringResource(Res.string.manage_failed), Modifier.padding(12.dp)
        .semantics { liveRegion = LiveRegionMode.Polite }, color = colors.error)
    undo?.let { refs ->
        FlowRow(Modifier.fillMaxWidth().padding(horizontal = 14.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(Res.string.maintenance_done, refs.size), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            StitchTextButton({ runAction { library.restore(refs); undo = null } }, Modifier.testTag("archiveUndo"), enabled = !busy) {
                Text(stringResource(Res.string.manage_undo))
            }
            StitchTextButton(openManagement, enabled = !busy) { Text(stringResource(Res.string.maintenance_manage)) }
        }
    }
    preview?.let { refs ->
        fun cancel() { if (!busy) preview = null }
        StitchAlertDialog(onDismissRequest = ::cancel, title = { Text(stringResource(Res.string.maintenance_reset)) },
            text = { Text(if (refs.isEmpty()) stringResource(Res.string.maintenance_empty)
                else stringResource(Res.string.maintenance_prompt, refs.size)) },
            confirmButton = {
                if (refs.isNotEmpty()) StitchTextButton({
                    runAction {
                        library.trash(refs)
                        undo = refs
                        preview = null
                    }
                }, Modifier.testTag("archiveResetConfirm"), enabled = !busy) {
                    Text(stringResource(Res.string.maintenance_confirm), color = colors.error)
                }
            },
            dismissButton = {
                StitchTextButton(::cancel, Modifier.testTag("archiveResetCancel"), enabled = !busy) {
                    Text(stringResource(Res.string.cancel_label))
                }
            })
    }
}
