package app.momently

import app.momently.data.rollingBackups
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.momently.data.DirectoryIssue
import app.momently.data.DirectoryReport
import app.momently.data.desktopWorkingDirectory
import app.momently.media.LibraryBackup
import app.momently.resources.*
import java.awt.EventQueue
import java.awt.KeyboardFocusManager
import java.nio.file.Path
import java.text.NumberFormat
import javax.swing.JFileChooser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

@Composable
internal actual fun WorkingDirectorySettings(backup: LibraryBackup, enabled: Boolean) {
    val directory = remember(backup) { backup.desktopWorkingDirectory() } ?: return
    val scope = rememberCoroutineScope()
    var expanded by remember(directory) { mutableStateOf(false) }
    var busy by remember(directory) { mutableStateOf(false) }
    var report by remember(directory) { mutableStateOf<DirectoryReport?>(null) }
    var error by remember(directory) { mutableStateOf<StringResource?>(null) }
    val move = LocalDesktopMove.current
    val state = move?.status?.collectAsState()?.value
    val pending = state?.pending
    val rollback = state?.rollback == true
    var confirmation by remember(directory) { mutableStateOf<Path?>(null) }
    fun schedule(target: Path?) {
        if (move == null || busy || !enabled) return
        busy = true
        confirmation = null
        error = null
        scope.launch {
            try {
                move.request(target)
                report = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = Res.string.folder_schedule_failed
            } finally {
                busy = false
            }
        }
    }
    confirmation?.let { path ->
        ConfirmDesktopMove(path, enabled, { confirmation = null }) { schedule(path) }
    }
    fun checkDirectory(choose: Boolean) {
        if (busy || !enabled) return
        busy = true
        error = null
        report = null
        scope.launch {
            var picking = choose
            try {
                val candidate = if (choose) chooseLocalFolder() else null
                picking = false
                report = directory.inspect(candidate)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = if (picking) Res.string.folder_picker_failed else Res.string.folder_failed
            } finally {
                busy = false
            }
        }
    }
    LaunchedEffect(directory, enabled) {
        if (enabled && report == null && error == null) checkDirectory(false)
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(Res.string.storage_location), Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium)
            report?.let {
                Text(stringResource(Res.string.storage_used_total, bytes(it.requiredBytes)),
                    Modifier.testTag("folderTotal"), fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        SettingsPanel(Modifier.fillMaxWidth()) {
            FlowRow(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).widthIn(min = 155.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    report?.let {
                        if (expanded) SelectionContainer {
                            Text(it.current.toString(), Modifier.testTag("folderPath"),
                                fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                        } else {
                            // Keep the account and parent directory private until details are requested.
                            it.current.fileName?.let { folder ->
                                Text("…${it.current.fileSystem.separator}$folder", Modifier.testTag("folderName"),
                                    fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        Text(stringResource(Res.string.folder_usage, bytes(it.databaseBytes), bytes(it.originalBytes)),
                            Modifier.testTag("folderUsage"), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (busy) BusyBar(Modifier.fillMaxWidth())
                }
                SettingsAction(stringResource(if (expanded) Res.string.folder_hide else Res.string.folder_details),
                    "folderDetails", enabled = enabled && !busy) {
                    expanded = !expanded
                    if (expanded && report == null) checkDirectory(false)
                    if (!expanded) report = report?.copy(target = null, issue = null, availableBytes = null)
                }
                SettingsAction(stringResource(Res.string.storage_change_folder), "folderCheck",
                    enabled = enabled && !busy && pending == null) {
                    expanded = true
                    checkDirectory(true)
                }
            }
        }
        state?.leftover?.let { path ->
            Text(stringResource(Res.string.rollback_leftover), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.error)
            if (expanded) SelectionContainer { Text(path.toString()) }
        }
        if (pending != null) {
            Text(stringResource(if (rollback) Res.string.rollback_pending else Res.string.folder_pending), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            if (expanded) SelectionContainer { Text(pending.toString()) }
            StitchOutlinedButton({ schedule(null) }, Modifier.testTag("folderCancelMove"), enabled = enabled && !busy) {
                Text(stringResource(if (rollback) Res.string.rollback_cancel else Res.string.folder_cancel_move))
            }
        }
        error?.let { Text(stringResource(it), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.error) }
        if (expanded) {
            val status = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            Text(stringResource(Res.string.folder_description), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            StitchTextButton({ checkDirectory(false) }, Modifier.testTag("folderRefresh"), enabled = enabled && !busy) {
                Text(stringResource(Res.string.folder_refresh))
            }
            val result = report
            result?.target?.let { path ->
                SelectionContainer { Text(path.toString()) }
                result.availableBytes?.let { space ->
                    Text(stringResource(Res.string.folder_space, bytes(result.requiredBytes), bytes(space)))
                }
                if (result.issue == null && pending == null) {
                    if (move != null) {
                        StitchButton({ confirmation = path }, Modifier.testTag("folderMove"), enabled = enabled && !busy) {
                            Text(stringResource(Res.string.folder_move))
                        }
                    } else Text(stringResource(Res.string.folder_override))
                }
                val label = when (result.issue) {
                    null -> Res.string.folder_ok
                    DirectoryIssue.INVALID -> Res.string.folder_invalid
                    DirectoryIssue.REMOTE -> Res.string.folder_remote
                    DirectoryIssue.NESTED -> Res.string.folder_nested
                    DirectoryIssue.OCCUPIED -> Res.string.folder_occupied
                    DirectoryIssue.PERMISSION -> Res.string.folder_permission
                    DirectoryIssue.CAPACITY -> Res.string.folder_capacity
                }
                Text(stringResource(label), status.testTag("folderResult"),
                    color = if (result.issue == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
            }
        }
        HorizontalDivider(Modifier.padding(top = 12.dp))
    }
}

private fun bytes(value: Long): String {
    val units = listOf("B", "KiB", "MiB", "GiB", "TiB")
    var size = value.toDouble()
    var index = 0
    while (size >= 1024 && index < units.lastIndex) {
        size /= 1024
        index++
    }
    val format = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 2 }
    return format.format(size) + " " + units[index]
}

private suspend fun chooseLocalFolder(): Path? = suspendCancellableCoroutine { result ->
    EventQueue.invokeLater {
        if (!result.isActive) return@invokeLater
        result.resumeWith(runCatching {
            val owner = KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow ?: return@runCatching null
            val picker = JFileChooser().apply { fileSelectionMode = JFileChooser.DIRECTORIES_ONLY }
            result.invokeOnCancellation { EventQueue.invokeLater { picker.cancelSelection() } }
            if (picker.showOpenDialog(owner) == JFileChooser.APPROVE_OPTION) picker.selectedFile.toPath() else null
        })
    }
}

@Composable
internal fun ConfirmDesktopMove(path: Path, enabled: Boolean, dismiss: () -> Unit, confirm: () -> Unit) {
    StitchAlertDialog(
        scrollBody = false,
        onDismissRequest = dismiss,
        title = { Text(stringResource(Res.string.folder_move)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SelectionContainer { Text(path.toString()) }
                Text(stringResource(Res.string.folder_move_explain))
            }
        },
        dismissButton = {
            StitchTextButton(dismiss, Modifier.testTag("folderDismiss")) { Text(stringResource(Res.string.cancel_label)) }
        },
        confirmButton = {
            StitchButton(confirm, Modifier.testTag("folderConfirm"), enabled = enabled) {
                Text(stringResource(Res.string.folder_confirm))
            }
        },
    )
}

@Composable
fun DesktopMoveNotice(move: DesktopMove) {
    val state by move.status.collectAsState()
    val outcome = state.outcome
    var shown by remember(move) { mutableStateOf(false) }
    if (shown || outcome == MoveOutcome.NONE) return
    MomentlyTheme {
        StitchAlertDialog(
            onDismissRequest = { shown = true },
            title = { Text(stringResource(Res.string.folder_heading)) },
            text = {
                Text(when (outcome) {
                    MoveOutcome.OPENED_COPY -> stringResource(Res.string.folder_opened_copy)
                    MoveOutcome.RESTORED -> stringResource(Res.string.rollback_success, state.unmatched)
                    MoveOutcome.ROLLBACK_FAILED -> stringResource(Res.string.rollback_failed)
                    else -> stringResource(Res.string.folder_kept_source)
                })
            },
            confirmButton = {
                StitchTextButton({ shown = true }, Modifier.testTag("folderNoticeDismiss")) {
                    Text(stringResource(Res.string.folder_notice_done))
                }
            },
        )
    }
}

@Composable
internal actual fun ArchiveLocation(backup: LibraryBackup, scheduled: Boolean) {
    val resolved by produceState<String?>(null, backup, scheduled) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { rollingBackups(backup, scheduled).directory.toString() }.getOrNull()
        }
    }
    // Keep the row in the first layout so finishing the lookup cannot move a control under the pointer.
    val path = resolved
    var copied by remember(path) { mutableStateOf<Boolean?>(null) }
    FlowRow(Modifier.fillMaxWidth().testTag("homeArchiveLocation").padding(horizontal = 16.dp, vertical = 14.dp),
        itemVerticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f).widthIn(min = 260.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(Res.string.home_backup_path), style = MaterialTheme.typography.labelLarge)
                Text(stringResource(if (scheduled) Res.string.rolling_policy else Res.string.local_policy),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            SelectionContainer {
                Text(path ?: "—", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            copied?.let { ok ->
                Text(stringResource(if (ok) Res.string.home_copy_success else Res.string.home_copy_failure),
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodySmall,
                    color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
            }
        }
        SettingsAction(stringResource(Res.string.home_copy_path), "homeCopyPath", enabled = path != null) {
            if (path == null) return@SettingsAction
            copied = try {
                val clipboard = java.awt.Toolkit.getDefaultToolkit().systemClipboard
                clipboard.setContents(java.awt.datatransfer.StringSelection(path), null)
                true
            } catch (_: Exception) { false }
        }
    }
    HorizontalDivider()
}
