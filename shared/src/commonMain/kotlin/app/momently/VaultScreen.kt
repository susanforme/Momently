package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import app.momently.media.*
import app.momently.resources.*
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private object VaultPage : NavigationEventInfo()

// One foreground timer per open library. The vault owns the due date and secure credentials.
@Composable
internal fun rememberVaultTimer(vault: BackupVault): (VaultSchedule) -> Unit {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val notify by rememberUpdatedState(LocalVaultSchedule.current)
    var enabled by remember(vault) { mutableStateOf<Boolean?>(null) }
    val update = remember(vault) {
        { saved: VaultSchedule ->
            enabled = saved.hours > 0
            notify(saved)
        }
    }
    LaunchedEffect(vault) {
        while (enabled == null) {
            try {
                val saved = vault.status()
                // A user-confirmed change takes precedence over a late startup read.
                if (enabled == null) update(saved)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Never treat a failed status read as consent to change the OS schedule.
                delay(60_000)
            }
        }
    }
    if (enabled != true) return update
    LaunchedEffect(vault, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (isActive) {
                try {
                    vault.runScheduledChecks()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // A storage or provider outage must not close the library. Status is read in settings.
                }
                delay(60_000)
            }
        }
    }
    return update
}

internal fun vaultDate(millis: Long): String {
    val date = Instant.fromEpochMilliseconds(millis).toLocalDateTime(TimeZone.currentSystemDefault())
    return date.date.toString() + " " + date.time.toString().take(8)
}

internal enum class VaultAction { Snapshot, Schedule, Disable, Connect, Watch, Merge, Recover, Archive, Trial, Rollback }

private class TrialResult(val version: VaultVersion, val summary: BackupSummary)
private class RecoveryPreview(val version: VaultVersion, val recovery: VaultRecovery)
private class SyncPreview(val review: VaultReview, val destination: VaultDestination)

@Composable
private fun VaultDestination.description(): String {
    val folder = location.ifBlank { stringResource(Res.string.vault_default) }
    val protection = stringResource(if (encrypted) Res.string.vault_encrypted else Res.string.vault_plain)
    return stringResource(Res.string.vault_sync_location) + " · " + stringResource(target.label) +
        " · " + folder + "\n" + protection
}

internal class VaultPrompt(
    val action: VaultAction, val description: String, val saved: VaultDestination? = null, val confirm: () -> Unit,
)

@Composable
internal fun VaultScreen(vault: BackupVault, back: () -> Unit, restore: (ImportReview) -> Unit) {
    var target by remember { mutableStateOf(VaultTarget.LOCAL) }
    var versions by remember { mutableStateOf<List<VaultVersion>?>(null) }
    var recovery by remember { mutableStateOf<RecoveryPreview?>(null) }
    var review by remember { mutableStateOf<SyncPreview?>(null) }
    var prompt by remember { mutableStateOf<VaultPrompt?>(null) }
    var schedule by remember { mutableStateOf<VaultSchedule?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var statusFailed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var reading by remember { mutableStateOf<Job?>(null) }
    var failure by remember { mutableStateOf<StringResource?>(null) }
    var notice by remember { mutableStateOf<StringResource?>(null) }
    var trial by remember { mutableStateOf<TrialResult?>(null) }
    var archive by remember { mutableStateOf<RetentionArchive?>(null) }
    var created by remember { mutableStateOf<VaultVersion?>(null) }
    val policy = currentMatchPolicy
    val notify by rememberUpdatedState(LocalVaultSchedule.current)
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val scroll = rememberScrollState()
    val idle = !busy && prompt == null
    fun clear() {
        failure = null
        notice = null
        created = null
        trial = null
        archive = null
    }
    fun up() {
        if (busy) return
        when {
            prompt != null -> prompt = null
            recovery != null -> { recovery = null; clear() }
            review != null -> { review = null; clear() }
            versions != null -> { versions = null; clear() }
            else -> back()
        }
    }
    fun launchVault(recovering: Boolean = false, cancellable: Boolean = false, action: suspend () -> Unit) {
        if (busy) return
        clear()
        busy = true
        scope.launch {
            try {
                if (cancellable) reading = coroutineContext.job
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: VaultChanged) {
                if (recovering) {
                    failure = Res.string.vault_recover_changed
                } else {
                    failure = Res.string.vault_changed
                    versions = null
                    refresh++
                }
            } catch (_: WorkIdentityConflict) {
                failure = Res.string.file_merge_conflict
            } catch (_: VaultLocked) {
                failure = Res.string.vault_locked
            } catch (_: VaultUnavailable) {
                failure = Res.string.vault_secure_error
            } catch (_: OriginalUnavailableException) {
                failure = Res.string.backup_original_unavailable
            } catch (_: Exception) {
                failure = Res.string.vault_error
            } finally {
                reading = null
                busy = false
                scroll.scrollTo(0)
            }
        }
    }
    LaunchedEffect(busy) { if (busy) scroll.scrollTo(0) }
    LaunchedEffect(vault, refresh) {
        while (isActive) {
            try {
                schedule = vault.status()
                statusFailed = false
                if (schedule?.hours == 0) break
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                statusFailed = true
            }
            delay(60_000)
        }
    }
    LaunchedEffect(review, versions, recovery) {
        scroll.scrollTo(0)
        focus.focusAfterLayout()
    }
    if (LocalNavigationEventDispatcherOwner.current != null) {
        NavigationBackHandler(state = rememberNavigationEventState(VaultPage), onBackCompleted = ::up)
    }
    val fields = recovery
    val comparison = review
    val history = versions
    val mode = when {
        fields != null -> Res.string.vault_recover_title
        comparison != null -> Res.string.vault_review
        history != null -> Res.string.vault_history
        else -> Res.string.vault_open
    }
    BoxWithConstraints(Modifier.fillMaxSize().onPreviewKeyEvent {
        if (it.key == Key.Escape && it.type == KeyEventType.KeyDown) {
            up()
            true
        } else false
    }, contentAlignment = Alignment.TopStart) {
        val short = fields != null && maxHeight < 430.dp * layoutFontScale.coerceAtLeast(1f)
        val compact = LocalShellCompact.current || maxWidth < 600.dp
        val inset = if (compact) 16.dp else 24.dp
        val label = stringResource(when {
            fields != null -> Res.string.vault_recover_back
            comparison != null -> Res.string.vault_skip
            history != null -> Res.string.vault_return
            else -> Res.string.vault_back
        })
        val backModifier = Modifier.focusRequester(focus).testTag("vaultBack")
        Column(Modifier.fillMaxSize()) {
            if (short) {
                StitchTextButton(::up, backModifier.padding(start = 8.dp), enabled = idle) { Text(label) }
            } else {
                SettingsDetailHeader(stringResource(mode), label, ::up, backModifier, idle)
            }
            Column(Modifier.widthIn(max = if (compact) 672.dp else DesktopSettingsMaxWidth)
                .weight(1f).fillMaxWidth()
                .then(if (fields == null) Modifier.verticalScroll(scroll) else Modifier)
                .padding(horizontal = inset, vertical = if (short) 4.dp else inset),
                verticalArrangement = Arrangement.spacedBy(Gap)) {
                if (busy) BusyBar(Modifier.fillMaxWidth().testTag("vaultBusy"))
                reading?.let { job ->
                    StitchTextButton({ job.cancel() }, Modifier.testTag("vaultStopRead")) {
                        Text(stringResource(Res.string.cancel_label))
                    }
                }
                (failure ?: notice)?.let {
                    Text(stringResource(it), Modifier.testTag("vaultNotice").semantics { liveRegion = LiveRegionMode.Polite },
                        color = if (failure == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                }
                created?.let { VersionLabel(it) }
                archive?.let {
                    SelectionContainer {
                        Text(stringResource(Res.string.archive_done, it.versions, it.location),
                            Modifier.testTag("vaultArchiveResult").semantics { liveRegion = LiveRegionMode.Polite })
                    }
                }
                if (comparison == null && history == null && !statusFailed && (schedule?.hours ?: 0) > 0) {
                    if (vault is DeviceWatch) {
                        val info = stringResource(Res.string.watch_info)
                        DeviceWatchSettings(vault, refresh, idle) { enable ->
                            launchVault {
                                if (enable) {
                                    val saved = vault.savedDestination()
                                    prompt = VaultPrompt(VaultAction.Watch, info, saved) {
                                        launchVault {
                                            vault.watchDestination(saved)
                                            refresh++
                                            vault.checkSavedSync()
                                        }
                                    }
                                } else {
                                    vault.watchDestination(null)
                                    refresh++
                                }
                            }
                        }
                    }
                    val explanation = stringResource(Res.string.vault_connect_info)
                    StitchOutlinedButton({
                        launchVault {
                            val saved = vault.savedDestination()
                            prompt = VaultPrompt(VaultAction.Connect, explanation, saved) {
                                launchVault {
                                    review = SyncPreview(vault.syncSaved(saved, policy), saved)
                                }
                            }
                        }
                    }, Modifier.testTag("vaultSyncSaved"), enabled = idle) {
                        Text(stringResource(Res.string.vault_sync_saved))
                    }
                    HorizontalDivider()
                }
                // Keep the form mounted but hidden while browsing. Credentials live only in the screen.
                key(target) {
                    val form = rememberVaultForm(target)
                    var archives by remember { mutableStateOf<List<String>?>(null) }
                    SettingsNavigationGuard(!idle || history != null || comparison != null ||
                        form.location.text.isNotEmpty() || form.username.text.isNotEmpty() ||
                        form.password.text.isNotEmpty() || form.repeat.text.isNotEmpty() || form.token.text.isNotEmpty())
                    when {
                        fields != null -> VaultRecoveryFields(fields.version, fields.recovery, idle, short) { message, keys ->
                            prompt = VaultPrompt(VaultAction.Recover, message) {
                                recovery = null
                                launchVault(recovering = true) {
                                    fields.recovery.confirm(keys)
                                    notice = Res.string.vault_recovered
                                }
                            }
                        }
                        comparison != null -> key(comparison.destination) {
                            val destination = comparison.destination.description()
                            Text(destination, Modifier.testTag("vaultSyncLocation"), style = MaterialTheme.typography.titleSmall)
                            fun replacePreview(next: VaultReview?) {
                                if (review !== comparison || busy) return
                                prompt = null
                                review = next?.let { SyncPreview(it, comparison.destination) }
                                if (next == null) failure = Res.string.vault_changed
                                else notice = Res.string.vault_preview_updated
                            }
                            val check = comparison.review.refresh
                            if (check != null) VaultWatch(comparison.review, check, idle, ::replacePreview)
                            key(comparison) {
                                val matching = comparison.review.matching
                                if (matching != null) {
                                    WorkPairPicker(matching.pairs, idle, submit = { matches ->
                                        if (review !== comparison) return@WorkPairPicker
                                        launchVault {
                                            try {
                                                review = SyncPreview(matching.review(matches), comparison.destination)
                                            } catch (changed: VaultChanged) {
                                                review = null
                                                throw changed
                                            }
                                        }
                                    }, cancel = ::up)
                                } else VaultChanges(comparison.review, idle, ::up) { description, remote ->
                                    if (review !== comparison) return@VaultChanges
                                    prompt = VaultPrompt(VaultAction.Merge, "$destination\n$description") {
                                        if (review !== comparison) return@VaultPrompt
                                        review = null
                                        launchVault {
                                            try {
                                                comparison.review.confirm(remote)
                                                notice = Res.string.vault_synced
                                            } catch (changed: VaultChanged) {
                                                val next = check?.invoke() ?: throw changed
                                                review = SyncPreview(next, comparison.destination)
                                                notice = Res.string.vault_preview_updated
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        history != null -> {
                            val tools = LocalRecoveryTools.current?.takeIf { form.encrypted }
                            trial?.let { result ->
                                val version = result.version
                                val name = vaultDate(version.millis) + " · " + version.id.take(10)
                                Text(stringResource(Res.string.trial_done, name),
                                    Modifier.testTag("vaultTrialResult").semantics { liveRegion = LiveRegionMode.Polite })
                                Summary(result.summary, "vaultTrialSummary")
                                tools?.schedule?.let { scheduleRollback ->
                                    val description = stringResource(Res.string.rollback_explain, name)
                                    StitchOutlinedButton({
                                        prompt = VaultPrompt(VaultAction.Rollback, description) {
                                            launchVault {
                                                scheduleRollback(vault, form.settings(), version, history.first().id)
                                                versions = null
                                                notice = Res.string.rollback_scheduled
                                            }
                                        }
                                    }, Modifier.testTag("vaultRollback"), enabled = idle) {
                                        Text(stringResource(Res.string.rollback_title))
                                    }
                                }
                                HorizontalDivider()
                            }
                            Text(stringResource(Res.string.vault_history_hint))
                            if (history.isEmpty()) Text(stringResource(Res.string.vault_empty), Modifier.testTag("vaultEmpty"))
                            var editor by remember(history) { mutableStateOf<RetentionEditor?>(null) }
                            var keep by remember(history) { mutableIntStateOf(5) }
                            var pins by remember(history) { mutableStateOf(emptySet<String>()) }
                            var audit by remember(history) { mutableStateOf<RetentionReview?>(null) }
                            fun togglePin(id: String) {
                                pins = if (id in pins) pins - id else pins + id
                                audit = null
                            }
                            val selection = editor
                            if (vault is VaultRetention && history.isNotEmpty()) {
                                StitchChoice(selection != null, {
                                    audit = null
                                    if (selection != null) editor = null
                                    else launchVault {
                                        val saved = vault.openRetention(form.settings(), history)
                                        keep = saved.keepRecent
                                        pins = saved.pinned
                                        editor = saved
                                    }
                                }, modifier = Modifier.testTag("vaultRetentionOpen"), enabled = idle, label = {
                                    Text(stringResource(Res.string.retention_open))
                                })
                                if (selection != null) {
                                    Text(stringResource(Res.string.retention_hint), style = MaterialTheme.typography.bodySmall)
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                                        for (count in (listOf(5, 10, 30) + selection.keepRecent).distinct().sorted()) {
                                            StitchChoice(keep == count, { keep = count; audit = null },
                                                modifier = Modifier.testTag("vaultKeep-$count"), enabled = idle, label = {
                                                    Text(stringResource(Res.string.retention_recent, count))
                                                })
                                        }
                                        // Keep older pins editable even after they leave the history page.
                                        for (id in selection.pinned - history.map { it.id }.toSet()) {
                                            StitchChoice(id in pins, { togglePin(id) }, enabled = idle, label = {
                                                Text(stringResource(Res.string.retention_older, id.take(12)))
                                            })
                                        }
                                    }
                                    StitchOutlinedButton({
                                        audit = null
                                        launchVault(cancellable = true) { audit = selection.preview(keep, pins) }
                                    }, Modifier.testTag("vaultRetention"), enabled = idle) {
                                        Text(stringResource(Res.string.retention_check))
                                    }
                                    audit?.let { checked ->
                                        val report = checked.versions
                                        Text(stringResource(Res.string.retention_summary, report.size,
                                            report.count { it.recent }, report.count { it.pinned },
                                            report.count { it.referencedByChild }),
                                            Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                                        StitchButton({
                                            audit = null
                                            launchVault {
                                                checked.save()
                                                editor = null
                                                notice = Res.string.retention_saved
                                            }
                                        }, Modifier.testTag("vaultRetentionSave"), enabled = idle) {
                                            Text(stringResource(Res.string.retention_save))
                                        }
                                        checked.archive?.let { copy ->
                                            val count = report.count { it.recent || it.pinned }
                                            val description = stringResource(Res.string.archive_explain, count, report.size)
                                            StitchOutlinedButton({
                                                prompt = VaultPrompt(VaultAction.Archive, description) {
                                                    audit = null
                                                    launchVault { archive = copy() }
                                                }
                                            }, Modifier.testTag("vaultArchive"), enabled = idle) {
                                                Text(stringResource(Res.string.archive_count, count))
                                            }
                                        }
                                    }
                                }
                            }
                            for (version in vaultPage(history, idle)) {
                                HorizontalDivider()
                                VersionLabel(version)
                                if (selection != null) {
                                    StitchChoice(version.id in pins, { togglePin(version.id) },
                                        modifier = Modifier.testTag("vaultPin-" + version.id), enabled = idle, label = {
                                            Text(stringResource(Res.string.retention_pin, vaultDate(version.millis)))
                                        })
                                }
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                                    StitchOutlinedButton({
                                        launchVault { restore(vault.restore(form.settings(), version)) }
                                    }, Modifier.testTag("vaultVersion-" + version.id), enabled = idle) {
                                        Text(stringResource(Res.string.vault_preview, vaultDate(version.millis)))
                                    }
                                    StitchOutlinedButton({
                                        launchVault {
                                            recovery = RecoveryPreview(version, vault.recover(form.settings(), version))
                                        }
                                    }, Modifier.testTag("vaultRecover-" + version.id), enabled = idle) {
                                        Text(stringResource(Res.string.vault_recover_open, vaultDate(version.millis)))
                                    }
                                    if (tools != null) {
                                        val name = vaultDate(version.millis) + " · " + version.id.take(10)
                                        val description = stringResource(Res.string.trial_explain, name)
                                        StitchOutlinedButton({
                                            prompt = VaultPrompt(VaultAction.Trial, description) {
                                                launchVault(cancellable = true) {
                                                    val summary = tools.verify(vault, form.settings(), version, history.first().id)
                                                    trial = TrialResult(version, summary)
                                                }
                                            }
                                        }, Modifier.testTag("vaultTrial-" + version.id), enabled = idle) {
                                            Text(stringResource(Res.string.trial_version, vaultDate(version.millis)))
                                        }
                                    }
                                }
                            }
                        }
                        else -> VaultFormContent(
                            form = form, absolute = vault.absoluteDirectories, idle = idle,
                            schedule = schedule, statusFailed = statusFailed,
                            retry = { refresh++ },
                            changeTarget = { clear(); target = it },
                            history = { archives = null; launchVault(cancellable = true) { versions = vault.history(form.settings()) } },
                            archives = archives,
                            listArchives = (vault as? VaultRetention)?.let { local ->
                                {
                                    if (archives == null) launchVault { archives = local.localArchives() }
                                    else archives = null
                                }
                            },
                            sync = {
                                launchVault {
                                    val settings = form.settings()
                                    val destination = VaultDestination(settings.target, settings.location, settings.encrypted)
                                    review = SyncPreview(vault.sync(settings, policy), destination)
                                }
                            },
                            originals = (vault as? OriginalExchange)?.let { exchange ->
                                {
                                    launchVault {
                                        val settings = form.settings()
                                        val destination = VaultDestination(settings.target, settings.location, settings.encrypted)
                                        review = SyncPreview(exchange.reviewOriginals(settings), destination)
                                    }
                                }
                            },
                            approve = { action, label, hours ->
                                prompt = VaultPrompt(action, label) {
                                    launchVault {
                                        if (action == VaultAction.Snapshot) {
                                            created = vault.backup(form.settings())
                                            notice = Res.string.vault_saved
                                        } else {
                                            vault.schedule(if (hours == 0) VaultSettings() else form.settings(), hours)
                                            refresh++
                                            val saved = vault.status()
                                            schedule = saved
                                            notify(saved)
                                            notice = if (hours == 0) Res.string.vault_disabled else Res.string.vault_scheduled
                                        }
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
    }
    prompt?.let { request ->
        Dialog(onDismissRequest = { prompt = null }) {
            StitchDialogSurface(Modifier.widthIn(max = 480.dp).fillMaxWidth(), shape = PanelShape) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(Gutter),
                    verticalArrangement = Arrangement.spacedBy(Gap)) {
                    val title = when (request.action) {
                        VaultAction.Snapshot -> Res.string.vault_snapshot
                        VaultAction.Schedule -> Res.string.vault_enable
                        VaultAction.Disable -> Res.string.vault_disable
                        VaultAction.Connect -> Res.string.vault_connect
                        VaultAction.Watch -> Res.string.watch_enable
                        VaultAction.Recover -> Res.string.vault_recover_apply
                        VaultAction.Merge -> Res.string.vault_sync_apply
                        VaultAction.Archive -> Res.string.archive_title
                        VaultAction.Trial -> Res.string.trial_title
                        VaultAction.Rollback -> Res.string.rollback_title
                    }
                    Text(stringResource(title), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                    val saved = request.saved?.description()
                    Text(if (saved == null) request.description else "$saved\n\n${request.description}",
                        Modifier.testTag("vaultQuestion"))
                    val cancel = remember(request) { FocusRequester() }
                    LaunchedEffect(request) { cancel.focusAfterLayout() }
                    StitchButton({
                        if (prompt === request) {
                            prompt = null
                            request.confirm()
                        }
                    }, Modifier.fillMaxWidth().testTag("vaultConfirm")) { Text(stringResource(title)) }
                    StitchTextButton({ prompt = null }, Modifier.fillMaxWidth().focusRequester(cancel).testTag("vaultCancel")) {
                        Text(stringResource(Res.string.cancel_label))
                    }
                }
            }
        }
    }
}

@Composable
private fun VersionLabel(version: VaultVersion) {
    Text(vaultDate(version.millis), style = MaterialTheme.typography.titleMedium)
    val art = stringResource(if (version.artwork) Res.string.vault_art else Res.string.vault_no_art)
    Text(stringResource(Res.string.vault_version, version.changedBlocks, art, version.id.take(10)),
        style = MaterialTheme.typography.bodyMedium)
}

@Composable
internal fun <T> vaultPage(items: List<T>, idle: Boolean): List<T> {
    val size = 25
    if (items.size <= size) return items
    var start by remember(items) { mutableIntStateOf(0) }
    val end = minOf(items.size, start + size)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
        StitchTextButton({ start -= size }, Modifier.testTag("vaultPrevious"), enabled = idle && start > 0) {
            Text(stringResource(Res.string.episodes_previous))
        }
        StitchTextButton({ start += size }, Modifier.testTag("vaultNext"), enabled = idle && end < items.size) {
            Text(stringResource(Res.string.server_next))
        }
    }
    Text("${start + 1}–$end / ${items.size}", Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    return items.subList(start, end)
}
