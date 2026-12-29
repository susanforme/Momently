package app.momently

import androidx.compose.foundation.layout.*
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
import app.momently.media.*
import app.momently.resources.*
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private object SettingsPage : NavigationEventInfo()

private data class SettingsConsent(
    val current: SyncOptions,
    val proposed: SyncOptions,
    val message: StringResource,
    val confirm: StringResource,
)

@Composable
internal fun SyncSettingsScreen(
    manager: ServerManager,
    profile: ServerProfile,
    onLinkedMedia: () -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val scroll = rememberScrollState()
    val connected by manager.connected.collectAsState(emptySet())
    val running by manager.progress.collectAsState(emptyMap())
    val progress = running[profile.id]
    val online = profile.id in connected
    var status by remember(profile) { mutableStateOf<SyncStatus?>(null) }
    var consent by remember(profile) { mutableStateOf<SettingsConsent?>(null) }
    var job by remember(profile) { mutableStateOf<Job?>(null) }
    var saving by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    var loadFailed by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<StringResource?>(null) }
    var notice by remember { mutableStateOf<StringResource?>(null) }
    val localBusy = saving || job != null
    val editable = !localBusy && progress == null && !loadFailed

    // The worker may complete in another process without emitting foreground progress.
    LaunchedEffect(manager, profile, revision, localBusy, progress != null) {
        if (localBusy) return@LaunchedEffect
        while (isActive) {
            try {
                status = manager.status(profile)
                loadFailed = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                loadFailed = true
            }
            delay(30_000)
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(error, loadFailed) {
        if (error != null || loadFailed) scroll.scrollTo(0)
    }

    fun save(current: SyncOptions, proposed: SyncOptions) {
        if (!editable) return
        if (status?.options != current) {
            error = Res.string.settings_changed
            return
        }
        saving = true
        notice = null
        error = null
        scope.launch {
            try {
                manager.configure(profile, proposed)
                status = manager.status(profile)
                notice = Res.string.settings_saved_options
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = when ((failure as? ServerFailure)?.reason) {
                    ServerError.VAULT -> when {
                        !proposed.remember -> Res.string.settings_forget_failed
                        !current.remember -> Res.string.settings_unavailable
                        else -> Res.string.settings_vault
                    }
                    ServerError.BUSY -> Res.string.settings_busy
                    ServerError.AUTH -> Res.string.settings_auth
                    else -> Res.string.settings_failed
                }
            } finally {
                saving = false
                revision++
            }
        }
    }

    fun start() {
        if (!editable || (!online && status?.options?.remember != true)) return
        notice = null
        error = null
        val manual = scope.launch {
            try {
                manager.runSync(profile)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = when ((failure as? ServerFailure)?.reason) {
                    ServerError.VAULT -> Res.string.settings_vault
                    ServerError.AUTH -> Res.string.settings_auth
                    ServerError.BUSY -> Res.string.settings_busy
                    ServerError.OFFLINE -> Res.string.server_network_error
                    else -> Res.string.settings_failed
                }
            }
        }
        job = manual
        manual.invokeOnCompletion {
            job = null
            revision++
        }
    }

    fun back() {
        if (consent != null) consent = null else if (!localBusy) onBack()
    }
    if (LocalNavigationEventDispatcherOwner.current != null) {
        NavigationBackHandler(state = rememberNavigationEventState(SettingsPage), onBackCompleted = ::back)
    }
    Box(Modifier.fillMaxSize().onPreviewKeyEvent {
        if (it.type == KeyEventType.KeyDown && it.key == Key.Escape) {
            back()
            true
        } else false
    }, contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 720.dp).fillMaxSize().padding(horizontal = Gutter)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                TextButton(::back, Modifier.testTag("settingsBack").focusRequester(focus), enabled = !localBusy) {
                    Text(stringResource(Res.string.server_up))
                }
                TextButton({ revision++; error = null; notice = null }, Modifier.testTag("settingsRefresh"), enabled = !localBusy) {
                    Text(stringResource(Res.string.server_refresh))
                }
                job?.let { active ->
                    OutlinedButton({ active.cancel() }, Modifier.testTag("settingsStop")) {
                        Text(stringResource(Res.string.settings_stop))
                    }
                }
            }
            val message = when {
                loadFailed -> Res.string.settings_status_failed
                saving -> Res.string.settings_saving
                job != null -> Res.string.settings_running
                else -> error ?: notice
            }
            if (message != null) {
                Text(stringResource(message), Modifier.testTag("settingsNotice").semantics { liveRegion = LiveRegionMode.Polite },
                    color = if (loadFailed || error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            }
            if (progress != null) {
                Text(stringResource(Res.string.settings_progress, progress.checked, progress.total), Modifier.testTag("settingsProgress"))
                Text(stringResource(Res.string.settings_remaining, progress.pulled, progress.conflicts, progress.watched),
                    Modifier.testTag("settingsProgressTotals"), style = MaterialTheme.typography.bodySmall)
                if (progress.total > 0) LinearProgressIndicator(
                    progress = { (progress.checked.toFloat() / progress.total).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                ) else LinearProgressIndicator(Modifier.fillMaxWidth())
            } else if (localBusy || status == null && !loadFailed) LinearProgressIndicator(Modifier.fillMaxWidth())
            Column(Modifier.fillMaxWidth().verticalScroll(scroll).padding(vertical = Gap),
                verticalArrangement = Arrangement.spacedBy(Gap)) body@{
                Text(stringResource(Res.string.settings_action), Modifier.semantics { heading() },
                    style = MaterialTheme.typography.headlineMedium)
                ProfileLabel(profile)
                val snapshot = status ?: return@body
                val options = snapshot.options
                SettingsHeading(Res.string.settings_session)
                Text(stringResource(when {
                    options.remember && !online -> Res.string.settings_disconnected
                    options.remember -> Res.string.settings_saved
                    online -> Res.string.settings_session_only
                    else -> Res.string.settings_signed_out
                }))
                if (options.remember) {
                    OutlinedButton({
                        consent = SettingsConsent(options, options.copy(remember = false, intervalMinutes = 0),
                            Res.string.settings_forget_prompt, Res.string.settings_forget)
                    }, Modifier.testTag("settingsForget"), enabled = editable) { Text(stringResource(Res.string.settings_forget)) }
                } else {
                    OutlinedButton({
                        consent = SettingsConsent(options, options.copy(remember = true),
                            Res.string.settings_remember_hint, Res.string.settings_remember)
                    }, Modifier.testTag("settingsRemember"), enabled = editable && online) {
                        Text(stringResource(Res.string.settings_remember))
                    }
                }
                HorizontalDivider()
                SettingsHeading(Res.string.settings_favorites)
                Text(stringResource(Res.string.settings_scope))
                Text(stringResource(if (options.pullFavorites) Res.string.settings_manual_pull else Res.string.settings_manual))
                OutlinedButton({
                    if (options.pullFavorites) save(options, options.copy(pullFavorites = false))
                    else consent = SettingsConsent(options, options.copy(pullFavorites = true),
                        Res.string.settings_consent_hint, Res.string.settings_confirm)
                }, Modifier.testTag("settingsFavorites"), enabled = editable) {
                    Text(stringResource(if (options.pullFavorites) Res.string.settings_disable else Res.string.settings_consent))
                }
                HorizontalDivider()
                SettingsHeading(Res.string.settings_watched)
                Text(stringResource(if (options.syncWatched) Res.string.settings_watched_on else Res.string.settings_watched_off),
                    Modifier.testTag("settingsWatchedStatus"))
                OutlinedButton({
                    if (options.syncWatched) save(options, options.copy(syncWatched = false))
                    else consent = SettingsConsent(options, options.copy(syncWatched = true),
                        Res.string.settings_watched_prompt, Res.string.settings_watched_allow)
                }, Modifier.testTag("settingsWatched"), enabled = editable) {
                    Text(stringResource(if (options.syncWatched) Res.string.settings_watched_stop else Res.string.settings_watched_start))
                }
                HorizontalDivider()
                Button(::start, Modifier.testTag("settingsRun"), enabled = editable && (online || options.remember)) {
                    Text(stringResource(Res.string.settings_run))
                }
                val reports = snapshot.history.sortedByDescending { it.at }
                SettingsHeading(Res.string.settings_last)
                val latest = reports.firstOrNull()
                if (latest == null) Text(stringResource(Res.string.settings_empty))
                else {
                    ReportCard(latest, "settingsLatest")
                }
                if (snapshot.unresolved > 0) {
                    Text(stringResource(Res.string.settings_conflict_hint))
                    OutlinedButton(onLinkedMedia, Modifier.testTag("settingsConflicts"), enabled = !localBusy) {
                        Text(stringResource(Res.string.settings_conflicts) + " (" + snapshot.unresolved + ")")
                    }
                }
                HorizontalDivider()
                SettingsHeading(Res.string.settings_interval)
                if (!options.remember) Text(stringResource(Res.string.settings_requires_saved))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                    intervals.forEach { (minutes, label) ->
                        FilterChip(options.intervalMinutes == minutes, {
                            if (options.intervalMinutes != minutes) save(options, options.copy(intervalMinutes = minutes))
                        }, { Text(stringResource(label)) }, Modifier.testTag("settingsInterval-" + minutes),
                            enabled = editable && options.remember)
                    }
                }
                if (options.intervalMinutes > 0 && snapshot.nextAt > 0L) {
                    Text(stringResource(Res.string.settings_next, localTime(snapshot.nextAt)))
                }
                Text(stringResource(Res.string.settings_limits), style = MaterialTheme.typography.bodySmall)
                if (reports.size > 1) {
                    HorizontalDivider()
                    SettingsHeading(Res.string.settings_history)
                    Text(stringResource(Res.string.settings_privacy), style = MaterialTheme.typography.bodySmall)
                    reports.drop(1).take(9).forEachIndexed { index, report -> ReportCard(report, "settingsHistory-" + index) }
                }
            }
        }
    }
    consent?.let { pending ->
        AlertDialog(onDismissRequest = { consent = null },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Gap)) {
                    ProfileLabel(profile)
                    Text(stringResource(pending.message))
                    if (pending.proposed.syncWatched && !pending.current.syncWatched) {
                        Text(stringResource(Res.string.settings_watched_warning), Modifier.testTag("settingsWatchedWarning"),
                            color = MaterialTheme.colorScheme.error)
                        if (profile.kind == ServerKind.EMBY) {
                            Text(stringResource(Res.string.settings_watched_emby), Modifier.testTag("settingsWatchedEmby"))
                        }
                    }
                }
            },
            confirmButton = {
                Button({ consent = null; save(pending.current, pending.proposed) }, Modifier.testTag("settingsConfirm"),
                    enabled = editable) { Text(stringResource(pending.confirm)) }
            },
            dismissButton = {
                TextButton({ consent = null }, Modifier.testTag("settingsCancel")) { Text(stringResource(Res.string.cancel_label)) }
            })
    }
}

private val intervals = listOf(
    0 to Res.string.settings_off,
    15 to Res.string.settings_quarter,
    60 to Res.string.settings_hour,
    360 to Res.string.settings_six,
    1440 to Res.string.settings_daily,
)

@Composable
private fun SettingsHeading(label: StringResource) {
    Text(stringResource(label), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
}

private fun localTime(epochMillis: Long): String {
    val date = Instant.fromEpochMilliseconds(epochMillis).toLocalDateTime(TimeZone.currentSystemDefault())
    return date.date.toString() + " " + date.time.toString().take(5)
}

@Composable
private fun ReportCard(report: SyncReport, tag: String) {
    val label = when (report.outcome) {
        SyncOutcome.SUCCESS -> Res.string.settings_success
        SyncOutcome.RETRY -> Res.string.settings_retry
        SyncOutcome.AUTH -> Res.string.settings_auth
        SyncOutcome.VAULT -> Res.string.settings_vault
        SyncOutcome.PAUSED -> Res.string.settings_paused
        SyncOutcome.FAILED -> Res.string.settings_error
    }
    Surface(Modifier.fillMaxWidth().testTag(tag), shape = PanelShape, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(Gap)) {
            Text(localTime(report.at), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(label), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(Res.string.settings_result, report.checked, report.pulled, report.conflicts, report.watched),
                Modifier.testTag(tag + "Totals"))
        }
    }
}
