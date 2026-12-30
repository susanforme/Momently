package app.momently

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private data class SnapshotChange(val expected: VaultSchedule, val hours: Int, val keep: Int)

@Composable
private fun intervalLabel(hours: Int): String = stringResource(when (hours) {
    1 -> Res.string.vault_hour
    6 -> Res.string.vault_six
    24 -> Res.string.vault_day
    168 -> Res.string.vault_week
    else -> Res.string.snapshot_month
})

@Composable
internal fun AutomaticBackup(
    vault: BackupVault, read: Result<VaultSchedule>?, compact: Boolean, enabled: Boolean, refresh: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val schedule = read?.getOrNull()
    val active = (schedule?.hours ?: 0) > 0
    val local = schedule?.keepRecent != null
    var pending by remember(vault) { mutableStateOf<SnapshotChange?>(null) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(Res.string.snapshot_title),
                Modifier.padding(horizontal = if (compact) 4.dp else 0.dp).semantics { heading() },
                style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.titleMedium,
                color = if (compact) colors.onSurfaceVariant else colors.onSurface)
            if (!compact) Text(stringResource(Res.string.snapshot_help), style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant)
        }
        SettingsPanel(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth()) {
                // Reading a saved destination would unlock its credentials. A running plan can also
                // target GitHub or WebDAV, so only label a new, explicitly local plan as local.
                val row = if (schedule == null) Modifier else Modifier.testTag("backupSchedule")
                    .toggleable(active, enabled, Role.Switch) { pending = SnapshotChange(schedule, if (active) 0 else 24, schedule.keepRecent ?: 7) }
                Row(Modifier.fillMaxWidth().then(row)
                    .padding(horizontal = if (compact) 14.dp else 16.dp, vertical = if (compact) 12.dp else 14.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(stringResource(if (schedule != null && (!active || local)) Res.string.snapshot_local else Res.string.home_snapshot),
                            style = MaterialTheme.typography.labelLarge)
                        if (read?.isFailure == true) Text(stringResource(Res.string.home_snapshot_unavailable),
                            color = colors.error, style = MaterialTheme.typography.bodySmall)
                        if (schedule != null) {
                            Text(when {
                                local -> intervalLabel(schedule.hours) + " · " +
                                    stringResource(Res.string.retention_recent, requireNotNull(schedule.keepRecent))
                                active -> stringResource(Res.string.vault_active, schedule.hours)
                                else -> stringResource(Res.string.stitch_settings_snapshot_off)
                            },
                                color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                            schedule.lastMillis?.let {
                                Text(stringResource(Res.string.vault_last, vaultDate(it)),
                                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                            }
                            if (schedule.failed) Text(stringResource(Res.string.vault_last_failed),
                                color = colors.error, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    when {
                        read == null -> BusySpinner(Modifier.size(20.dp))
                        schedule == null -> SettingsAction(stringResource(Res.string.load_again),
                            "backupScheduleRetry", enabled = enabled, click = refresh)
                        else -> Box(Modifier.size(44.dp, 24.dp)
                            .background(if (active) colors.primary else colors.surfaceVariant, CircleShape).padding(4.dp),
                            contentAlignment = if (active) Alignment.CenterEnd else Alignment.CenterStart) {
                            Spacer(Modifier.size(16.dp).shadow(1.dp, CircleShape)
                                .background(if (active) colors.onPrimary else colors.surfaceContainerLowest))
                        }
                    }
                }
                if (schedule != null && (!active || local)) {
                    val hours = if (active) schedule.hours else 24
                    val keep = schedule.keepRecent ?: 7
                    val periods = (listOf(24, 168, 720) + hours).distinct().sorted()
                    val counts = (listOf(3, 7, 14, 30) + keep).distinct().sorted()
                    HorizontalDivider()
                    SettingsSegments(stringResource(Res.string.snapshot_frequency),
                        periods.map { "snapshotPeriod-$it" to intervalLabel(it) }, "snapshotPeriod-$hours",
                        note = if (compact) null else stringResource(Res.string.snapshot_frequency_note),
                        enabled = enabled && active) { key ->
                        val value = key.substringAfterLast('-').toInt()
                        if (value != hours) pending = SnapshotChange(schedule, value, keep)
                    }
                    HorizontalDivider()
                    SettingsSegments(stringResource(Res.string.snapshot_keep),
                        counts.map { "snapshotKeep-$it" to stringResource(Res.string.snapshot_count, it) },
                        "snapshotKeep-$keep", note = if (compact) null else stringResource(
                            if (vault.rollingArchives) Res.string.rolling_policy else Res.string.snapshot_keep_note),
                        enabled = enabled && active) { key ->
                        val value = key.substringAfterLast('-').toInt()
                        if (value != keep) pending = SnapshotChange(schedule, hours, value)
                    }
                }
            }
        }
    }
    pending?.let { change ->
        SnapshotConsent(vault, change, refresh) { pending = null }
    }
}

@Composable
private fun SnapshotConsent(vault: BackupVault, change: SnapshotChange, refresh: () -> Unit, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    val notify = LocalVaultSchedule.current
    val expected = change.expected
    val stopping = change.hours == 0
    val updating = !stopping && expected.hours > 0
    val form = rememberVaultForm(VaultTarget.LOCAL)
    var hours by remember { mutableIntStateOf(change.hours) }
    var keep by remember { mutableIntStateOf(change.keep) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<StringResource?>(null) }
    val matches = form.password.text.contentEquals(form.repeat.text)
    val valid = form.password.text.validBackupPassword()
    AlertDialog(onDismissRequest = { if (!busy) close() },
        title = { Text(stringResource(if (stopping) Res.string.snapshot_current else Res.string.snapshot_local)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (stopping) {
                    Text(stringResource(Res.string.vault_active, expected.hours))
                    Text(stringResource(Res.string.snapshot_stop))
                    Text(stringResource(Res.string.vault_stop_info))
                } else if (updating) {
                    Text(intervalLabel(hours) + " · " + stringResource(Res.string.retention_recent, keep))
                    Text(stringResource(Res.string.snapshot_frequency_note))
                    Text(stringResource(if (vault.rollingArchives) Res.string.rolling_policy else Res.string.snapshot_keep_note))
                } else {
                    Text(stringResource(Res.string.snapshot_help))
                    val intervals = listOf(1 to Res.string.vault_hour, 6 to Res.string.vault_six,
                        24 to Res.string.vault_day, 168 to Res.string.vault_week, 720 to Res.string.snapshot_month)
                    val choices = intervals.map { (value, label) ->
                        SelectOption(stringResource(label), "snapshotHours-$value", value == hours)
                    }
                    StitchSelect(choices.single { it.checked }.label, "snapshotHours", choices,
                        Modifier.fillMaxWidth(), field = true, enabled = !busy,
                        description = stringResource(Res.string.vault_schedule)) { hours = intervals[it].first }
                    val counts = listOf(3, 7, 14, 30)
                    val options = counts.map { SelectOption(stringResource(Res.string.retention_recent, it),
                        "snapshotCopies-$it", keep == it) }
                    StitchSelect(options.single { it.checked }.label, "snapshotCopies", options,
                        Modifier.fillMaxWidth(), field = true, enabled = !busy,
                        description = stringResource(Res.string.snapshot_keep)) { keep = counts[it] }
                    if (vault.rollingArchives) {
                        LocalSettingsHome.current?.backup?.let { ArchiveLocation(it, scheduled = true) }
                    } else Text(stringResource(Res.string.snapshot_keep_note), style = MaterialTheme.typography.bodySmall)
                    Text(stringResource(Res.string.vault_password_hint), style = MaterialTheme.typography.bodySmall)
                    BackupSecret(form.password, "snapshotPassword", Res.string.protection_password,
                        !busy, form.password.text.isNotEmpty() && !valid)
                    BackupSecret(form.repeat, "snapshotRepeat", Res.string.vault_repeat,
                        !busy, form.repeat.text.isNotEmpty() && !matches)
                    if (form.repeat.text.isNotEmpty() && !matches) Text(stringResource(Res.string.protection_mismatch),
                        color = MaterialTheme.colorScheme.error)
                    BackupToggle(form.artwork, Res.string.vault_include, "snapshotArtwork", !busy) { form.artwork = it }
                    Text(stringResource(Res.string.vault_consent, hours), style = MaterialTheme.typography.bodySmall)
                }
                if (busy) BusyBar(Modifier.fillMaxWidth())
                problem?.let { Text(stringResource(it), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton({
                if (busy) return@TextButton
                busy = true
                problem = null
                scope.launch {
                    try {
                        if (vault.status() != expected) throw VaultChanged()
                        when {
                            stopping -> vault.schedule(VaultSettings(), 0)
                            updating -> vault.updateLocalSchedule(expected, hours, keep)
                            else -> vault.scheduleLocal(form.settings(), hours, keep)
                        }
                        notify(vault.status())
                        close()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        problem = when (failure) {
                            is VaultChanged -> Res.string.vault_changed
                            is VaultLocked -> Res.string.vault_locked
                            is VaultUnavailable -> Res.string.vault_secure_error
                            else -> Res.string.vault_error
                        }
                    } finally {
                        busy = false
                        refresh()
                    }
                }
            }, Modifier.testTag("snapshotConfirm"), enabled = !busy && (stopping || updating || valid && matches)) {
                Text(stringResource(when {
                    stopping -> Res.string.vault_disable
                    updating -> Res.string.snapshot_save
                    else -> Res.string.vault_enable
                }))
            }
        },
        dismissButton = {
            TextButton(close, Modifier.testTag("snapshotCancel"), enabled = !busy) {
                Text(stringResource(Res.string.cancel_label))
            }
        },
    )
}
