package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import app.momently.media.BackupSummary
import app.momently.media.ImportChangedException
import app.momently.media.ImportReview
import app.momently.media.LibraryBackup
import app.momently.media.LibraryNotEmptyException
import app.momently.media.MediaRef
import app.momently.media.OriginalUnavailableException
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private object BackupPage : NavigationEventInfo()

private enum class Operation(val label: StringResource, val error: StringResource) {
    Export(Res.string.backup_exporting, Res.string.backup_save_failed),
    Selection(Res.string.backup_exporting, Res.string.selection_failed),
    Csv(Res.string.csv_busy, Res.string.csv_failed),
    Open(Res.string.backup_reading, Res.string.backup_open_failed),
    Unlock(Res.string.protection_opening, Res.string.protection_failed),
    Choose(Res.string.import_checking, Res.string.backup_open_failed),
    Restore(Res.string.backup_restoring, Res.string.backup_restore_failed),
}

// A preview owns the exact bytes the user reviewed. Never save the payload to platform UI state.
@Composable
internal fun BackupScreen(backup: LibraryBackup, files: BackupFiles, onBack: () -> Unit) {
    var vaultOpen by remember(backup) { mutableStateOf(false) }
    var exporting by remember(backup) { mutableStateOf<Operation?>(null) }
    var sealedFile by remember(backup) { mutableStateOf<String?>(null) }
    var includeArtwork by remember(backup) { mutableStateOf(false) }
    var choosing by remember(backup) { mutableStateOf(false) }
    var selected by remember(backup, choosing) { mutableStateOf(emptySet<MediaRef>()) }
    var preview by remember(backup) { mutableStateOf<ImportReview?>(null) }
    var fullPreview by remember(backup) { mutableStateOf<ImportReview?>(null) }
    var reviewing by remember(backup) { mutableStateOf(false) }
    var restored by remember(backup) { mutableStateOf<BackupSummary?>(null) }
    var busy by remember { mutableStateOf<Operation?>(null) }
    var notice by remember { mutableStateOf<StringResource?>(null) }
    var error by remember { mutableStateOf<StringResource?>(null) }
    val scope = rememberCoroutineScope()
    val backFocus = remember { FocusRequester() }
    val selectionFocus = remember { FocusRequester() }
    val desktop = LocalDesktopWindow.current != null
    var previousSelection by remember(backup) { mutableStateOf(false) }
    val scroll = rememberScrollState()

    fun cancelSelection() {
        if (busy != null) return
        choosing = false
        includeArtwork = false
        notice = null
        error = null
    }

    fun back() {
        if (busy != null) return
        if (exporting != null || sealedFile != null) {
            exporting = null
            sealedFile = null
            error = null
        } else if (reviewing) {
            reviewing = false
            error = null
        } else if (preview != null) {
            preview = fullPreview
            fullPreview = null
            error = null
        } else if (choosing && restored == null) cancelSelection()
        else onBack()
    }

    fun start(operation: Operation, subset: Set<MediaRef> = emptySet(), password: String? = null) {
        if (busy != null) return
        val envelope = sealedFile
        val approved = preview
        val refs = selected
        val artwork = includeArtwork
        if (operation == Operation.Selection && (!choosing || refs.isEmpty())) return
        if (operation == Operation.Export && choosing) return
        if (operation == Operation.Restore && (reviewing || approved?.summary?.canRestore != true)) return
        if (operation == Operation.Choose && (!reviewing || subset.isEmpty())) return
        busy = operation
        notice = null
        error = null
        scope.launch {
            try {
                when (operation) {
                    Operation.Export, Operation.Selection -> {
                        val json = if (operation == Operation.Selection) backup.exportSelection(refs, artwork)
                        else backup.exportJson(artwork)
                        val payload = if (password != null) checkNotNull(backup.protection).encrypt(json, password)
                            else json
                        notice = if (files.save(payload)) Res.string.backup_saved
                        else Res.string.backup_cancelled
                    }
                    Operation.Csv -> {
                        notice = if (files.save(backup.exportCsv(), ExportFormat.CSV)) Res.string.csv_saved
                        else Res.string.backup_cancelled
                    }
                    Operation.Open -> {
                        val json = files.open()
                        if (json == null) {
                            notice = Res.string.backup_cancelled
                        } else if (backup.protection?.encrypted(json) == true) {
                            sealedFile = json
                        } else {
                            preview = backup.review(json)
                        }
                    }
                    Operation.Unlock -> {
                        val json = checkNotNull(backup.protection).decrypt(checkNotNull(envelope), checkNotNull(password))
                        sealedFile = null
                        preview = backup.review(json)
                    }
                    Operation.Choose -> {
                        val original = checkNotNull(fullPreview ?: approved)
                        val picked = checkNotNull(original.select)(subset)
                        fullPreview = original
                        preview = picked
                        reviewing = false
                    }
                    Operation.Restore -> {
                        restored = checkNotNull(approved).confirm()
                        preview = null
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: OriginalUnavailableException) {
                error = Res.string.backup_original_unavailable
            } catch (_: ImportChangedException) {
                preview = null
                error = Res.string.backup_changed
            } catch (_: LibraryNotEmptyException) {
                preview = null
                error = Res.string.backup_blocked
            } catch (_: IllegalArgumentException) {
                preview = null
                error = when (operation) {
                    Operation.Open, Operation.Restore -> Res.string.backup_invalid
                    Operation.Unlock -> if (sealedFile != null) operation.error else Res.string.backup_invalid
                    else -> operation.error
                }
            } catch (_: Exception) {
                error = if (operation == Operation.Unlock && sealedFile == null) Res.string.backup_invalid
                    else operation.error
            } finally {
                if (preview == null) {
                    reviewing = false
                    fullPreview = null
                }
                busy = null
                scroll.scrollTo(0)
            }
        }
    }

    fun export(operation: Operation) {
        if (busy != null) return
        if (backup.protection == null) start(operation) else {
            notice = null
            error = null
            exporting = operation
        }
    }
    val vault = backup.vault
    if (vault != null && vaultOpen) {
        VaultScreen(vault, back = { vaultOpen = false }) { review ->
            preview = review
            vaultOpen = false
        }
        return
    }
    if (LocalNavigationEventDispatcherOwner.current != null) {
        NavigationBackHandler(state = rememberNavigationEventState(BackupPage), onBackCompleted = ::back)
    }
    val pending = preview
    val result = restored
    val idle = busy == null && sealedFile == null && exporting == null
    if (sealedFile != null || exporting != null) {
        BackupPasswordDialog(unlock = sealedFile != null, busy = busy != null,
            failed = error == Res.string.protection_failed, dismiss = ::back) { password ->
            val operation = exporting ?: Operation.Unlock
            exporting = null
            start(operation, password = password)
        }
    }
    LaunchedEffect(pending, result, idle, choosing, reviewing) {
        if (idle) {
            // The selection entry and cancel button share a requester, but never coexist.
            if (choosing != previousSelection && pending == null && result == null) {
                if (desktop) selectionFocus.requestFocus()
            } else {
                backFocus.requestFocus()
            }
            previousSelection = choosing
        }
    }
    Column(
        Modifier.fillMaxSize().onPreviewKeyEvent {
            if (it.type == KeyEventType.KeyDown && it.key == Key.Escape) {
                back()
                true
            } else false
        },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            Modifier.widthIn(max = 680.dp).fillMaxSize().verticalScroll(scroll).padding(Gutter),
            verticalArrangement = Arrangement.spacedBy(Gap),
        ) {
            TextButton(::back, Modifier.focusRequester(backFocus).testTag("backupBack"), enabled = idle) {
                Text(stringResource(when {
                    reviewing || fullPreview != null -> Res.string.import_return
                    pending != null -> Res.string.backup_cancel
                    choosing && result == null -> Res.string.selection_cancel
                    else -> Res.string.backup_back
                }))
            }
            Text(
                stringResource(when {
                    result != null -> Res.string.backup_restored
                    pending != null -> Res.string.backup_preview
                    else -> Res.string.backup_title
                }),
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.headlineMedium,
            )
            val message = busy?.label ?: error ?: notice
            if (message != null) {
                Text(
                    stringResource(message),
                    Modifier.testTag("backupNotice").semantics { liveRegion = LiveRegionMode.Polite },
                    color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                )
            }
            if (!idle) BusyBar(Modifier.fillMaxWidth())
            when {
                result != null -> Summary(result, "backupResult")
                pending != null && reviewing -> ImportPicker(fullPreview ?: pending, idle) {
                    start(Operation.Choose, it)
                }
                pending != null -> {
                    if (pending.entries.isNotEmpty()) {
                        if (fullPreview != null) Text(stringResource(Res.string.import_partial),
                            Modifier.testTag("importPartial").semantics { liveRegion = LiveRegionMode.Polite })
                        OutlinedButton(
                            { reviewing = true; error = null },
                            Modifier.testTag("importInspect"), enabled = idle,
                        ) { Text(stringResource(Res.string.import_inspect)) }
                    }
                    val append = pending.skipped != null
                    pending.skipped?.let {
                        Text(stringResource(Res.string.backup_append_info))
                        SummaryRow(Res.string.backup_skipped, it)
                    }
                    Summary(pending.summary, "backupPreview")
                    if (pending.summary.canRestore) {
                        if (!append) Text(stringResource(Res.string.backup_confirm_hint))
                        Button(
                            { start(Operation.Restore) },
                            Modifier.heightIn(min = 48.dp).testTag("backupConfirm"),
                            enabled = idle,
                        ) { Text(stringResource(if (append) Res.string.backup_append else Res.string.backup_confirm)) }
                    } else {
                        Text(
                            stringResource(if (append) Res.string.backup_no_additions else Res.string.backup_blocked),
                            Modifier.testTag("backupBlocked"),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
                else -> {
                    if (vault != null && !choosing) {
                        OutlinedButton({
                            notice = null
                            error = null
                            vaultOpen = true
                        }, Modifier.testTag("backupVault").heightIn(min = 48.dp), enabled = idle) {
                            Text(stringResource(Res.string.vault_open))
                        }
                        HorizontalDivider()
                    }
                    SectionTitle(Res.string.backup_export_title)
                    Text(stringResource(if (choosing) Res.string.selection_help else Res.string.backup_export_info))
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("backupArtwork")
                        .toggleable(includeArtwork, enabled = idle, role = Role.Checkbox) {
                            includeArtwork = it
                            notice = null
                            error = null
                        },
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Gap)) {
                        Checkbox(includeArtwork, onCheckedChange = null, enabled = idle)
                        Text(stringResource(Res.string.backup_artwork), modifier = Modifier.weight(1f))
                    }
                    Surface(shape = PanelShape, color = MaterialTheme.colorScheme.surfaceContainer) {
                        Text(stringResource(if (backup.protection != null) Res.string.protection_default
                            else Res.string.backup_privacy), Modifier.fillMaxWidth().padding(Gutter))
                    }
                    if (choosing) {
                        BackupSelection(backup, idle, includeArtwork, selected, select = {
                            selected = it
                            notice = null
                            error = null
                        }, cancelFocus = selectionFocus, cancel = ::cancelSelection, export = { export(Operation.Selection) })
                    } else {
                        Button(
                            { export(Operation.Export) },
                            Modifier.heightIn(min = 48.dp).testTag("backupExport"),
                            enabled = idle,
                        ) { Text(stringResource(Res.string.backup_export)) }
                        OutlinedButton(
                            { choosing = true; notice = null; error = null },
                            Modifier.heightIn(min = 48.dp).focusRequester(selectionFocus).testTag("backupChoose"),
                            enabled = idle,
                        ) { Text(stringResource(Res.string.selection_open)) }
                    }
                    HorizontalDivider(Modifier.padding(vertical = Gap))
                    SectionTitle(Res.string.backup_restore_title)
                    Text(stringResource(Res.string.backup_restore_info))
                    OutlinedButton(
                        { start(Operation.Open) },
                        Modifier.heightIn(min = 48.dp).testTag("backupOpen"),
                        enabled = idle,
                    ) { Text(stringResource(Res.string.backup_open)) }
                    HorizontalDivider(Modifier.padding(vertical = Gap))
                    SectionTitle(Res.string.csv_title)
                    if (choosing) Text(stringResource(Res.string.selection_csv), style = MaterialTheme.typography.bodySmall)
                    Text(stringResource(Res.string.csv_info))
                    Text(stringResource(Res.string.csv_privacy), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton(
                        { start(Operation.Csv) },
                        Modifier.heightIn(min = 48.dp).testTag("backupCsv"),
                        enabled = idle,
                    ) { Text(stringResource(Res.string.csv_export)) }
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(title: StringResource) {
    Text(stringResource(title), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
}

@Composable
private fun Summary(summary: BackupSummary, tag: String) {
    SettingsPanel(Modifier.fillMaxWidth().testTag(tag)) {
        Column(Modifier.padding(Gutter), verticalArrangement = Arrangement.spacedBy(Gap)) {
            SummaryRow(Res.string.backup_summary_movies, summary.movies)
            SummaryRow(Res.string.backup_summary_games, summary.games)
            SummaryRow(Res.string.backup_summary_series, summary.series)
            SummaryRow(Res.string.backup_summary_songs, summary.songs)
            HorizontalDivider()
            SummaryRow(Res.string.backup_summary_events, summary.events)
            if (summary.originals > 0) SummaryRow(Res.string.backup_summary_originals, summary.originals)
            if (summary.uncheckedOriginals) {
                Text(stringResource(Res.string.backup_no_digest), color = MaterialTheme.colorScheme.error)
            }
            if (summary.sources > 0) SummaryRow(Res.string.backup_summary_sources, summary.sources)
        }
    }
}

@Composable
private fun SummaryRow(label: StringResource, value: Int) {
    Row(Modifier.semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(Gap)) {
        Text(stringResource(label), Modifier.weight(1f))
        Text(value.toString(), style = MaterialTheme.typography.titleMedium)
    }
}
