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
import app.momently.data.ArchiveInput
import app.momently.data.LocalRotationException
import app.momently.data.exportComplete
import app.momently.data.reviewComplete
import app.momently.media.VaultLocked
import app.momently.media.BackupSummary
import app.momently.media.FileMergePlan
import app.momently.media.FileMergeReview
import app.momently.media.WorkIdentityConflict
import app.momently.media.ImportChangedException
import app.momently.media.ImportReview
import app.momently.media.LibraryBackup
import app.momently.media.LibraryNotEmptyException
import app.momently.media.MediaRef
import app.momently.media.OriginalUnavailableException
import app.momently.media.exportXlsx
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private object BackupPage : NavigationEventInfo()

private enum class Operation(val label: StringResource, val error: StringResource) {
    Local(Res.string.backup_exporting, Res.string.local_failed),
    Archive(Res.string.backup_exporting, Res.string.complete_failed),
    ReadArchive(Res.string.backup_reading, Res.string.complete_invalid),
    Export(Res.string.backup_exporting, Res.string.backup_save_failed),
    Selection(Res.string.backup_exporting, Res.string.selection_failed),
    Csv(Res.string.csv_busy, Res.string.csv_failed),
    Workbook(Res.string.backup_xlsx_busy, Res.string.backup_xlsx_failed),
    Open(Res.string.backup_reading, Res.string.backup_open_failed),
    Unlock(Res.string.protection_opening, Res.string.protection_failed),
    Choose(Res.string.import_checking, Res.string.backup_open_failed),
    Match(Res.string.import_checking, Res.string.file_merge_error),
    Compare(Res.string.import_checking, Res.string.file_merge_error),
    Merge(Res.string.file_merge_busy, Res.string.file_merge_error),
    Restore(Res.string.backup_restoring, Res.string.backup_restore_failed),
}

// A preview owns the exact bytes the user reviewed. Never save the payload to platform UI state.
@Composable
internal fun BackupScreen(backup: LibraryBackup, files: BackupFiles, onBack: () -> Unit) {
    val bundles = files as? CompleteFiles
    var archive by remember(backup) { mutableStateOf<(() -> ArchiveInput)?>(null) }
    val home = LocalSettingsHome.current
    val fromSettings = remember(backup) { home?.backup === backup && home.storageShortcut }
    var storage by remember(backup) { mutableStateOf(fromSettings) }
    var vaultOpen by remember(backup) { mutableStateOf(false) }
    var exporting by remember(backup) { mutableStateOf<Operation?>(null) }
    var sealedFile by remember(backup) { mutableStateOf<String?>(null) }
    var includeArtwork by remember(backup) { mutableStateOf(false) }
    var encrypted by remember(backup) { mutableStateOf(true) }
    var choosing by remember(backup) { mutableStateOf(false) }
    var selected by remember(backup, choosing) { mutableStateOf(emptySet<MediaRef>()) }
    var preview by remember(backup) { mutableStateOf<ImportReview?>(null) }
    var fullPreview by remember(backup) { mutableStateOf<ImportReview?>(null) }
    val policy = currentMatchPolicy
    var mergePlan by remember(backup) { mutableStateOf<FileMergePlan?>(null) }
    var mergeReview by remember(backup) { mutableStateOf<FileMergeReview?>(null) }
    var merged by remember(backup) { mutableStateOf(false) }
    var reviewing by remember(backup) { mutableStateOf(false) }
    var restored by remember(backup) { mutableStateOf<BackupSummary?>(null) }
    var busy by remember { mutableStateOf<Operation?>(null) }
    var notice by remember { mutableStateOf<StringResource?>(null) }
    var error by remember { mutableStateOf<StringResource?>(null) }
    val scope = rememberCoroutineScope()
    val backFocus = remember { FocusRequester() }
    val selectionFocus = remember { FocusRequester() }
    val storageFocus = remember { FocusRequester() }
    var previousStorage by remember(backup) { mutableStateOf(storage) }
    val desktop = LocalDesktopWindow.current != null
    var previousSelection by remember(backup) { mutableStateOf(false) }
    val scroll = rememberScrollState()
    val storageScroll = rememberScrollState()

    fun cancelSelection() {
        if (busy != null) return
        choosing = false
        encrypted = true
        includeArtwork = false
        notice = null
        error = null
    }

    fun back() {
        if (busy != null) return
        if (exporting != null || sealedFile != null || archive != null) {
            archive = null
            exporting = null
            sealedFile = null
            encrypted = true
            error = null
        } else if (mergePlan != null) {
            if (mergeReview == null || mergePlan?.pairs.isNullOrEmpty()) mergePlan = null
            mergeReview = null
            error = null
        } else if (reviewing) {
            reviewing = false
            error = null
        } else if (preview != null) {
            preview = fullPreview
            fullPreview = null
            error = null
        } else if (choosing && restored == null) cancelSelection()
        else if (storage && !fromSettings && restored == null) {
            storage = false
            encrypted = true
            notice = null
            error = null
        } else onBack()
    }

    fun start(
        operation: Operation, subset: Set<MediaRef> = emptySet(), password: String? = null,
        matches: Map<MediaRef, MediaRef> = emptyMap(), decisions: Map<String, Boolean> = emptyMap(),
    ) {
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
                    Operation.Local -> {
                        val report = (files as LocalBackupFiles).saveLocal(backup) { emit ->
                            backup.exportComplete(null, password, emit)
                        }
                        notice = if (report.omissions.isEmpty()) Res.string.local_saved else Res.string.complete_partial
                    }
                    Operation.Archive -> {
                        val report = checkNotNull(bundles).saveArchive { emit ->
                            backup.exportComplete(if (choosing) refs else null, password, emit)
                        }
                        if (report == null) notice = Res.string.backup_cancelled
                        else if (report.omissions.isNotEmpty()) error = Res.string.complete_partial
                        else notice = Res.string.backup_saved
                    }
                    Operation.ReadArchive -> {
                        val open = archive ?: checkNotNull(bundles).openArchive()
                        if (open == null) notice = Res.string.backup_cancelled
                        else try {
                            preview = backup.reviewComplete(password, open)
                            archive = null
                        } catch (_: VaultLocked) {
                            archive = open
                        }
                    }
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
                    Operation.Workbook -> {
                        notice = if (files.saveWorkbook(backup.exportXlsx())) Res.string.backup_xlsx_done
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
                    Operation.Match -> {
                        val plan = checkNotNull(approved?.merge)(policy)
                        if (plan.pairs.isEmpty()) mergeReview = plan.review(emptyMap())
                        mergePlan = plan
                    }
                    Operation.Compare -> mergeReview = checkNotNull(mergePlan).review(matches)
                    Operation.Merge -> {
                        restored = checkNotNull(mergeReview).confirm(decisions)
                        merged = true
                        preview = null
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
            } catch (_: LocalRotationException) {
                error = Res.string.local_prune_failed
            } catch (_: LibraryNotEmptyException) {
                preview = null
                error = Res.string.backup_blocked
            } catch (_: WorkIdentityConflict) {
                error = Res.string.file_merge_conflict
            } catch (_: IllegalArgumentException) {
                if (operation == Operation.ReadArchive && archive != null) {
                    error = Res.string.protection_failed
                    return@launch
                }
                preview = null
                error = when (operation) {
                    Operation.Open, Operation.Restore -> Res.string.backup_invalid
                    Operation.Unlock -> if (sealedFile != null) operation.error else Res.string.backup_invalid
                    else -> operation.error
                }
            } catch (_: Exception) {
                error = when {
                    operation == Operation.ReadArchive && archive != null -> Res.string.protection_failed
                    operation == Operation.Unlock && sealedFile == null -> Res.string.backup_invalid
                    else -> operation.error
                }
            } finally {
                if (preview == null) {
                    mergeReview = null
                    mergePlan = null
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
    LaunchedEffect(home, backup) {
        if (home == null || home.backup !== backup) return@LaunchedEffect
        home.storageShortcut = false
        if (home.quickBackup) {
            home.quickBackup = false
            export(if (files is LocalBackupFiles) Operation.Local else Operation.Export)
        }
    }
    if (vault != null && vaultOpen) {
        VaultScreen(vault, back = { vaultOpen = false }) { review ->
            preview = review
            vaultOpen = false
        }
        return
    }
    SettingsNavigationGuard(archive != null || busy != null || exporting != null || sealedFile != null || choosing || preview != null)
    if (LocalNavigationEventDispatcherOwner.current != null) {
        NavigationBackHandler(state = rememberNavigationEventState(BackupPage), onBackCompleted = ::back)
    }
    val plan = mergePlan
    val comparison = mergeReview
    val pending = preview
    val result = restored
    val idle = archive == null && busy == null && sealedFile == null && exporting == null
    if (archive != null || sealedFile != null || exporting != null) {
        BackupPasswordDialog(unlock = archive != null || sealedFile != null, initiallyEncrypted = encrypted, busy = busy != null,
            failed = error == Res.string.protection_failed, dismiss = ::back,
            destination = if (exporting == Operation.Local) ({ ArchiveLocation(backup) }) else null) { password ->
            val operation = exporting ?: if (archive != null) Operation.ReadArchive else Operation.Unlock
            exporting = null
            encrypted = true
            start(operation, password = password)
        }
    }
    LaunchedEffect(pending, result, idle, choosing, reviewing, storage) {
        if (idle) {
            // Both the responsive header and the action rows subcompose during measurement.
            withFrameNanos { }
            // The selection entry and cancel button share a requester, but never coexist.
            if (previousStorage && !storage && !choosing && pending == null && result == null) {
                storageFocus.requestFocus()
            } else if (choosing != previousSelection && pending == null && result == null) {
                if (desktop) selectionFocus.requestFocus()
            } else {
                backFocus.requestFocus()
            }
            previousStorage = storage
            previousSelection = choosing
        }
    }
    val screen = Modifier.fillMaxSize().onPreviewKeyEvent {
        if (it.type == KeyEventType.KeyDown && it.key == Key.Escape) {
            back()
            true
        } else false
    }
    if (result == null && pending == null && !choosing) {
        LaunchedEffect(notice) {
            if (notice != null) {
                delay(2_600)
                notice = null
            }
        }
        fun resetFeedback() {
            notice = null
            error = null
        }
        val actions = BackupActions(
            scheduler = vault,
            openStorage = if (home == null && bundles == null && vault == null) null else ({
                resetFeedback()
                encrypted = true
                storage = true
            }),
            back = ::back,
            vault = if (vault == null) null else ({
                resetFeedback()
                encrypted = true
                vaultOpen = true
            }),
            artwork = { includeArtwork = it; resetFeedback() },
            protect = if (backup.protection == null) null else ({ encrypted = it; resetFeedback() }),
            export = { export(Operation.Export) },
            choose = { choosing = true; resetFeedback() },
            open = { encrypted = true; start(Operation.Open) },
            workbook = { start(Operation.Workbook) },
            csv = { start(Operation.Csv) },
            archive = bundles?.let { { export(Operation.Archive) } },
            restoreArchive = bundles?.let { { encrypted = true; start(Operation.ReadArchive) } },
        )
        BackupHome(screen, if (storage) storageScroll else scroll, actions, backFocus, selectionFocus,
            includeArtwork, encrypted, idle,
            busy?.label ?: error ?: notice, error = error != null, completed = notice != Res.string.backup_cancelled,
            busy = busy != null, storage = storage, restoreStorageFocus = storageFocus)
        return
    }
    Column(screen.verticalScroll(scroll)) {
        SettingsDetailHeader(
            stringResource(when {
                merged -> Res.string.file_merge_complete
                result != null -> Res.string.backup_restored
                plan != null -> Res.string.file_merge_title
                pending != null -> Res.string.backup_preview
                else -> Res.string.backup_title
            }),
            stringResource(when {
                comparison != null && !plan?.pairs.isNullOrEmpty() -> Res.string.file_merge_return
                plan != null || reviewing || fullPreview != null -> Res.string.import_return
                pending != null -> Res.string.backup_cancel
                choosing && result == null -> Res.string.selection_cancel
                else -> Res.string.backup_back
            }),
            ::back, Modifier.focusRequester(backFocus).testTag("backupBack"), idle,
        )
        val compact = LocalShellCompact.current
        Column(
            Modifier.widthIn(max = if (compact) 672.dp else DesktopSettingsMaxWidth)
                .fillMaxWidth().padding(if (compact) 16.dp else 24.dp),
            verticalArrangement = Arrangement.spacedBy(Gap),
        ) {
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
                comparison != null -> FileMergeChanges(comparison, idle,
                    confirm = { start(Operation.Merge, decisions = it) }, cancel = ::back)
                plan != null -> WorkPairPicker(plan.pairs, idle,
                    submit = { start(Operation.Compare, matches = it) }, cancel = ::back)
                pending != null && reviewing -> ImportPicker(fullPreview ?: pending, idle) {
                    start(Operation.Choose, it)
                }
                pending != null -> {
                    if (pending.merge != null) {
                        SectionTitle(Res.string.file_merge_title)
                        Text(stringResource(Res.string.file_merge_hint))
                        StitchButton({ start(Operation.Match) }, Modifier.testTag("backupMerge"), enabled = idle) {
                            Text(stringResource(Res.string.file_merge_review))
                        }
                        HorizontalDivider()
                        SectionTitle(Res.string.file_merge_append_title)
                    }
                    if (pending.entries.isNotEmpty()) {
                        if (fullPreview != null) Text(stringResource(Res.string.import_partial),
                            Modifier.testTag("importPartial").semantics { liveRegion = LiveRegionMode.Polite })
                        StitchOutlinedButton(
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
                        StitchButton(
                            { start(Operation.Restore) },
                            Modifier.heightIn(min = 48.dp).testTag("backupConfirm"),
                            enabled = idle,
                        ) { Text(stringResource(if (append) Res.string.backup_append else Res.string.backup_confirm)) }
                    } else {
                        Text(
                            stringResource(if (append) Res.string.backup_no_additions else Res.string.backup_blocked),
                            Modifier.testTag("backupBlocked"),
                            color = if (pending.merge != null) MaterialTheme.colorScheme.onSurfaceVariant
                                else MaterialTheme.colorScheme.error,
                        )
                    }
                }
                else -> {
                    SectionTitle(Res.string.backup_export_title)
                    Text(stringResource(Res.string.selection_help))
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("backupArtwork")
                        .toggleable(includeArtwork, enabled = idle, role = Role.Checkbox) {
                            includeArtwork = it
                            notice = null
                            error = null
                        },
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Gap)) {
                        StitchCheckbox(includeArtwork, onCheckedChange = null, enabled = idle)
                        Text(stringResource(Res.string.backup_artwork), modifier = Modifier.weight(1f))
                    }
                    Surface(shape = PanelShape, color = MaterialTheme.colorScheme.surfaceContainer) {
                        Text(stringResource(if (backup.protection != null) Res.string.protection_default
                            else Res.string.backup_privacy), Modifier.fillMaxWidth().padding(Gutter))
                    }
                    BackupSelection(backup, idle, includeArtwork, selected, select = {
                        selected = it
                        notice = null
                        error = null
                    }, cancelFocus = selectionFocus, cancel = ::cancelSelection, export = { export(Operation.Selection) })
                    if (bundles != null) {
                        Text(stringResource(Res.string.complete_hint))
                        StitchOutlinedButton({ export(Operation.Archive) }, Modifier.testTag("archiveSelected"),
                            enabled = idle && selected.isNotEmpty()) { Text(stringResource(Res.string.complete_selected)) }
                    }
                    HorizontalDivider(Modifier.padding(vertical = Gap))
                    SectionTitle(Res.string.backup_restore_title)
                    Text(stringResource(Res.string.backup_restore_info))
                    StitchOutlinedButton(
                        { start(Operation.Open) },
                        Modifier.heightIn(min = 48.dp).testTag("backupOpen"),
                        enabled = idle,
                    ) { Text(stringResource(Res.string.backup_open)) }
                    HorizontalDivider(Modifier.padding(vertical = Gap))
                    SectionTitle(Res.string.csv_title)
                    Text(stringResource(Res.string.selection_csv), style = MaterialTheme.typography.bodySmall)
                    Text(stringResource(Res.string.csv_info))
                    Text(stringResource(Res.string.csv_privacy), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    BackupSheetActions(idle, { start(Operation.Workbook) }, { start(Operation.Csv) })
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
internal fun Summary(summary: BackupSummary, tag: String) {
    SettingsPanel(Modifier.fillMaxWidth().testTag(tag)) {
        Column(Modifier.padding(Gutter), verticalArrangement = Arrangement.spacedBy(Gap)) {
            SummaryRow(Res.string.backup_summary_movies, summary.movies)
            SummaryRow(Res.string.backup_summary_games, summary.games)
            SummaryRow(Res.string.backup_summary_series, summary.series)
            SummaryRow(Res.string.backup_summary_songs, summary.songs)
            if (summary.artists > 0) SummaryRow(Res.string.complete_artists, summary.artists)
            if (summary.albums > 0) SummaryRow(Res.string.complete_albums, summary.albums)
            if (summary.omitted > 0) SummaryRow(Res.string.complete_omitted, summary.omitted)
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
