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
    onAdd: (() -> Unit)? = null,
    onSelect: ((ServerProfile?) -> Unit)? = null,
    onRemove: ((String) -> Unit)? = null,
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
    var intervalDraft by remember(profile) { mutableStateOf<Pair<SyncOptions, SyncOptions>?>(null) }
    var discard by remember(profile) { mutableStateOf(false) }
    val dirty = intervalDraft != null
    SettingsNavigationGuard(dirty || saving)
    var preview by remember(profile) { mutableStateOf(false) }
    if (preview) {
        WatchedPreviewScreen(manager, profile) {
            preview = false
            revision++
        }
        return
    }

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
    LaunchedEffect(Unit) { focus.focusAfterLayout() }
    LaunchedEffect(error, loadFailed) {
        if (error != null || loadFailed) scroll.scrollTo(0)
    }

    fun save(current: SyncOptions, proposed: SyncOptions) {
        if (!editable) return
        if (status?.options != current) {
            intervalDraft = null
            error = Res.string.settings_changed
            return
        }
        saving = true
        notice = null
        error = null
        scope.launch {
            try {
                if (manager.status(profile).options != current) {
                    error = Res.string.settings_changed
                    intervalDraft = null
                    return@launch
                }
                manager.configure(profile, proposed)
                intervalDraft = null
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
        when {
            consent != null -> consent = null
            localBusy -> Unit
            dirty -> discard = true
            else -> onBack()
        }
    }
    if (LocalNavigationEventDispatcherOwner.current != null) {
        NavigationBackHandler(state = rememberNavigationEventState(SettingsPage), onBackCompleted = ::back)
    }
    Box(Modifier.fillMaxSize().onPreviewKeyEvent {
        if (it.type == KeyEventType.KeyDown && it.key == Key.Escape) {
            back()
            true
        } else false
    }, contentAlignment = Alignment.TopStart) {
        Column(Modifier.fillMaxSize()) {
            SettingsDetailHeader(
                stringResource(Res.string.home_sources_title), stringResource(Res.string.server_up),
                ::back, Modifier.testTag("settingsBack").focusRequester(focus), enabled = !localBusy,
                action = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (!LocalShellCompact.current) Text(profile.kind.label + " · " + profile.name,
                            Modifier.widthIn(max = 156.dp), maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        SettingsAction(stringResource(Res.string.home_check_now), "settingsRun", Glyph.Refresh,
                            enabled = editable && !dirty && (online || status?.options?.remember == true), click = ::start)
                        if (onAdd != null && !LocalShellCompact.current) {
                            SettingsAction(stringResource(Res.string.stitch_settings_server_add), "settingsAdd", Glyph.Plus,
                                filled = true, enabled = !localBusy && !dirty, click = onAdd)
                        }
                    }
                },
            )
            val compact = LocalShellCompact.current
            val inset = if (compact) 16.dp else 24.dp
            Column(Modifier.widthIn(max = if (compact) 768.dp else DesktopSettingsMaxWidth)
                .fillMaxSize().padding(horizontal = inset)) {
                val refresh = @Composable {
                    SettingsAction(stringResource(Res.string.server_refresh), "settingsRefresh",
                        Glyph.Refresh, enabled = !localBusy) { revision++; error = null; notice = null }
                }
                if (loadFailed) refresh()
                job?.let { active ->
                    StitchOutlinedButton({ active.cancel() }, Modifier.testTag("settingsStop")) {
                        Text(stringResource(Res.string.settings_stop))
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
                    Text(stringResource(Res.string.settings_remaining, progress.conflicts),
                        Modifier.testTag("settingsProgressTotals"), style = MaterialTheme.typography.bodySmall)
                    if (progress.total > 0) StitchProgress(
                        progress = { (progress.checked.toFloat() / progress.total).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    ) else BusyBar(Modifier.fillMaxWidth())
                } else if (localBusy || status == null && !loadFailed) BusyBar(Modifier.fillMaxWidth())
                Column(Modifier.fillMaxWidth().verticalScroll(scroll).padding(top = inset, bottom = 48.dp),
                    verticalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 16.dp)) body@{
                    if (onSelect != null) SourceTabs(manager, profile, !localBusy && !dirty, onSelect)
                    ConnectionDetails(profile, online)
                    val snapshot = status ?: return@body
                    val options = snapshot.options
                    SettingsSection(Res.string.stitch_settings_source_policy) {
                        PolicyRow(Res.string.settings_session, when {
                            options.remember && !online -> Res.string.settings_disconnected
                            options.remember -> Res.string.settings_saved
                            online -> Res.string.settings_session_only
                            else -> Res.string.settings_signed_out
                        }) {
                            if (options.remember) {
                                SettingsAction(stringResource(Res.string.settings_forget), "settingsForget", enabled = editable && !dirty) {
                                    consent = SettingsConsent(options, options.copy(remember = false, intervalMinutes = 0),
                                        Res.string.settings_forget_prompt, Res.string.settings_forget)
                                }
                            } else {
                                SettingsAction(stringResource(Res.string.settings_remember), "settingsRemember",
                                    enabled = editable && !dirty && online) {
                                    consent = SettingsConsent(options, options.copy(remember = true),
                                        Res.string.settings_remember_hint, Res.string.settings_remember)
                                }
                            }
                        }
                        HorizontalDivider()
                        PolicyRow(Res.string.settings_watched, Res.string.settings_watched_scope) {
                            SettingsAction(stringResource(Res.string.settings_watched_start), "settingsWatchedPreview",
                                enabled = editable && !dirty && (online || options.remember)) {
                                error = null
                                notice = null
                                preview = true
                            }
                        }
                        HorizontalDivider()
                        PolicyRow(Res.string.settings_checks, Res.string.settings_scope)
                        HorizontalDivider()
                        val scheduleHint = when {
                            !options.remember -> stringResource(Res.string.settings_requires_saved)
                            !dirty && options.intervalMinutes > 0 && snapshot.nextAt > 0L ->
                                stringResource(Res.string.settings_next, localTime(snapshot.nextAt))
                            else -> null
                        }
                        PolicyRow(Res.string.settings_interval, Res.string.settings_limits, scheduleHint) {
                            val selectedInterval = intervalDraft?.second?.intervalMinutes ?: options.intervalMinutes
                            val choices = intervals.map { (minutes, label) ->
                                SelectOption(stringResource(label), "settingsInterval-$minutes", selectedInterval == minutes,
                                    hint = when (minutes) {
                                        360 -> stringResource(Res.string.select_recommended)
                                        1440 -> stringResource(Res.string.select_power_saving)
                                        else -> null
                                    })
                            }
                            StitchSelect(choices.first { it.checked }.label, "settingsInterval", choices,
                                Modifier.widthIn(max = if (compact) 320.dp else 184.dp).fillMaxWidth(),
                                field = true, enabled = editable && options.remember,
                                description = stringResource(Res.string.settings_interval)) { index ->
                                val minutes = intervals[index].first
                                notice = null
                                error = null
                                val proposed = options.copy(intervalMinutes = minutes)
                                if (compact && !dirty) {
                                    if (options != proposed) save(options, proposed)
                                } else intervalDraft = (options to proposed).takeUnless { options == proposed }
                            }
                        }
                    }
                    val reports = snapshot.history.sortedByDescending { it.at }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { SettingsHeading(Res.string.settings_last) }
                        if (!loadFailed) refresh()
                    }
                    val latest = reports.firstOrNull()
                    if (latest == null) Text(stringResource(Res.string.settings_empty))
                    else {
                        ReportCard(latest, "settingsLatest")
                    }
                    if (snapshot.unresolved > 0) {
                        Text(stringResource(Res.string.settings_conflict_hint))
                        StitchOutlinedButton(onLinkedMedia, Modifier.testTag("settingsConflicts"), enabled = !localBusy && !dirty) {
                            Text(stringResource(Res.string.settings_conflicts) + " (" + snapshot.unresolved + ")")
                        }
                    }
                    if (reports.size > 1) {
                        HorizontalDivider()
                        SettingsHeading(Res.string.settings_history)
                        Text(stringResource(Res.string.settings_privacy), style = MaterialTheme.typography.bodySmall)
                        reports.drop(1).take(9).forEachIndexed { index, report -> ReportCard(report, "settingsHistory-" + index) }
                    }
                    if (onRemove != null || !compact || dirty) {
                        HorizontalDivider()
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (onRemove != null) {
                                val account = profile.name + " · " + profile.username + " · " + profile.baseUrl
                                val prompt = stringResource(Res.string.server_remove_prompt, account)
                                StitchOutlinedButton({ onRemove(prompt) }, Modifier.testTag("settingsRemove"),
                                    shape = PanelShape, enabled = editable && !dirty) {
                                    Text(stringResource(Res.string.stitch_settings_source_disconnect),
                                        color = if (editable && !dirty) MaterialTheme.colorScheme.error else LocalContentColor.current)
                                }
                            }
                            if (!compact || dirty) {
                                SettingsAction(stringResource(Res.string.settings_save_changes), "settingsSave",
                                    filled = true, enabled = editable && dirty) {
                                    intervalDraft?.let { (original, proposed) -> save(original, proposed) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (discard) StitchAlertDialog(
        onDismissRequest = { discard = false },
        text = { Text(stringResource(Res.string.confirm_discard)) },
        confirmButton = {
            StitchTextButton({ discard = false; intervalDraft = null; onBack() }, Modifier.testTag("settingsDiscard")) {
                Text(stringResource(Res.string.discard))
            }
        },
        dismissButton = {
            StitchTextButton({ discard = false }, Modifier.testTag("settingsContinue")) {
                Text(stringResource(Res.string.continue_edit))
            }
        },
    )
    consent?.let { pending ->
        StitchAlertDialog(scrollBody = false, onDismissRequest = { consent = null },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Gap)) {
                    ProfileLabel(profile)
                    Text(stringResource(pending.message))
                }
            },
            confirmButton = {
                StitchButton({ consent = null; save(pending.current, pending.proposed) }, Modifier.testTag("settingsConfirm"),
                    enabled = editable) { Text(stringResource(pending.confirm)) }
            },
            dismissButton = {
                StitchTextButton({ consent = null }, Modifier.testTag("settingsCancel")) { Text(stringResource(Res.string.cancel_label)) }
            })
    }
}

@Composable
private fun PolicyRow(
    label: StringResource, detail: StringResource, hint: String? = null, action: (@Composable () -> Unit)? = null,
) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
        val description = @Composable { modifier: Modifier ->
            Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(label), style = MaterialTheme.typography.labelLarge)
                if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall)
                Text(stringResource(detail), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (maxWidth < 480.dp * layoutFontScale) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                description(Modifier)
                action?.invoke()
            }
        } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            description(Modifier.weight(1f))
            action?.invoke()
        }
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
internal fun ReportCard(report: SyncReport, tag: String) {
    val label = when (report.outcome) {
        SyncOutcome.SUCCESS -> Res.string.settings_success
        SyncOutcome.RETRY -> Res.string.settings_retry
        SyncOutcome.AUTH -> Res.string.settings_auth
        SyncOutcome.VAULT -> Res.string.settings_vault
        SyncOutcome.PAUSED -> Res.string.settings_paused
        SyncOutcome.FAILED -> Res.string.settings_error
    }
    SettingsPanel(Modifier.fillMaxWidth().testTag(tag)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val success = report.outcome == SyncOutcome.SUCCESS
                StitchIcon(if (success) Glyph.Check else Glyph.Info, Modifier.size(18.dp),
                    tint = if (success) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.secondary)
                Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                Text(localTime(report.at), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(stringResource(Res.string.settings_result, report.checked, report.conflicts),
                Modifier.testTag(tag + "Totals"))
            if (report.watched > 0) Text(stringResource(Res.string.settings_watched_history, report.watched))
        }
    }
}
