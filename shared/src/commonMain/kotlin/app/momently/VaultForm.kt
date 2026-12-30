package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.momently.media.*
import app.momently.resources.*
import org.jetbrains.compose.resources.stringResource

internal class VaultForm(val target: VaultTarget) {
    val location = TextFieldState()
    val username = TextFieldState()
    val token = TextFieldState()
    val password = TextFieldState()
    val repeat = TextFieldState()
    var encrypted by mutableStateOf(true)
    var artwork by mutableStateOf(false)

    fun settings() = VaultSettings(
        target, location.text.toString().trim(), username.text.toString(), token.text.toString(),
        encrypted, if (encrypted) password.text.toString() else "", artwork,
    )

    fun clear() {
        location.clearText()
        username.clearText()
        token.clearText()
        password.clearText()
        repeat.clearText()
    }
}

@Composable
internal fun rememberVaultForm(target: VaultTarget): VaultForm {
    val data = LocalAppearance.current?.data
    val form = remember(target, data) { VaultForm(target).apply { artwork = data?.vaultArtwork == true } }
    DisposableEffect(form) { onDispose { form.clear() } }
    return form
}

internal val VaultTarget.label
    get() = when (this) {
        VaultTarget.LOCAL -> Res.string.vault_local
        VaultTarget.GITHUB -> Res.string.vault_github
        VaultTarget.WEBDAV -> Res.string.vault_dav
    }

@Composable
private fun VaultSection(title: String) {
    HorizontalDivider()
    Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
}

@Composable
internal fun VaultFormContent(
    form: VaultForm, absolute: Boolean, idle: Boolean, schedule: VaultSchedule?, statusFailed: Boolean,
    retry: () -> Unit, changeTarget: (VaultTarget) -> Unit, history: () -> Unit, sync: () -> Unit,
    approve: (VaultAction, String, Int) -> Unit,
    originals: (() -> Unit)? = null,
    archives: List<String>? = null, listArchives: (() -> Unit)? = null,
) {
    val target = form.target
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Text(stringResource(Res.string.vault_intro))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (option in VaultTarget.entries) {
            StitchChoice(target == option, { changeTarget(option) }, { Text(stringResource(option.label)) },
                Modifier.testTag("vaultTarget-" + option.name), enabled = idle)
        }
    }
    val location = form.location.text.toString().trim()
    val validLocation = when (target) {
        VaultTarget.LOCAL -> true
        VaultTarget.GITHUB -> location.count { it == '/' } == 1 && location.split('/').all { it.isNotBlank() }
        VaultTarget.WEBDAV -> location.startsWith("https://") && location.length > 8 && location.none { it in "@?#" }
    }
    val label = when (target) {
        VaultTarget.LOCAL -> Res.string.vault_folder
        VaultTarget.GITHUB -> Res.string.vault_repo
        VaultTarget.WEBDAV -> Res.string.vault_address
    }
    OutlinedTextField(form.location, Modifier.fillMaxWidth().testTag("vaultLocation"), enabled = idle,
        label = { Text(stringResource(label)) }, isError = !validLocation && location.isNotEmpty(),
        shape = PanelShape, colors = stitchFieldColors(),
        lineLimits = androidx.compose.foundation.text.input.TextFieldLineLimits.SingleLine)
    Text(stringResource(when (target) {
        VaultTarget.LOCAL -> if (absolute) Res.string.vault_desktop_hint else Res.string.vault_local_hint
        VaultTarget.GITHUB -> Res.string.vault_github_hint
        VaultTarget.WEBDAV -> Res.string.vault_dav_hint
    }), style = MaterialTheme.typography.bodySmall, color = muted)
    if (target == VaultTarget.LOCAL && listArchives != null) {
        StitchTextButton(listArchives, Modifier.testTag("vaultLocalArchives"), enabled = idle) {
            Text(stringResource(if (archives == null) Res.string.archive_list else Res.string.archive_hide))
        }
        if (archives?.isEmpty() == true) Text(stringResource(Res.string.archive_empty))
        for (name in vaultPage(archives.orEmpty(), idle)) {
            StitchOutlinedButton({
                form.clear()
                form.encrypted = true
                form.location.setTextAndPlaceCursorAtEnd(name)
                listArchives()
            }, Modifier.testTag("vaultLocal-" + name), enabled = idle) { Text(name) }
        }
    }
    if (target == VaultTarget.WEBDAV) {
        OutlinedTextField(form.username, Modifier.fillMaxWidth().testTag("vaultUsername"), enabled = idle,
            label = { Text(stringResource(Res.string.vault_username)) },
            shape = PanelShape, colors = stitchFieldColors(),
            lineLimits = androidx.compose.foundation.text.input.TextFieldLineLimits.SingleLine)
    }
    if (target != VaultTarget.LOCAL) {
        BackupSecret(form.token, "vaultToken", if (target == VaultTarget.GITHUB) Res.string.vault_token
            else Res.string.vault_app_password, idle)
    }
    BackupToggle(form.encrypted, Res.string.protection_encrypt, "vaultEncrypt", idle) {
        form.password.clearText()
        form.repeat.clearText()
        form.encrypted = it
    }
    val password = form.password.text
    val repeat = form.repeat.text
    val matches = password.contentEquals(repeat)
    if (form.encrypted) {
        Text(stringResource(Res.string.vault_password_hint), style = MaterialTheme.typography.bodySmall)
        val invalid = password.isNotEmpty() && !password.validBackupPassword()
        BackupSecret(form.password, "vaultPassword", Res.string.protection_password, idle, invalid)
        if (invalid) Text(stringResource(Res.string.protection_size), color = MaterialTheme.colorScheme.error)
        val mismatch = repeat.isNotEmpty() && !matches
        BackupSecret(form.repeat, "vaultRepeat", Res.string.vault_repeat, idle, mismatch)
        if (mismatch) Text(stringResource(Res.string.protection_mismatch), color = MaterialTheme.colorScheme.error)
    } else Text(stringResource(Res.string.vault_plain), Modifier.testTag("vaultPlainWarning")
        .semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
    val canRead = idle && validLocation && (target == VaultTarget.LOCAL || form.token.text.isNotBlank()) &&
        (target != VaultTarget.WEBDAV || form.username.text.isNotBlank()) &&
        (!form.encrypted || password.validBackupPassword())
    val canWrite = canRead && (!form.encrypted || matches)
    val destination = stringResource(target.label) + " · " + location.ifBlank { stringResource(Res.string.vault_default) }
    val protection = stringResource(if (form.encrypted) Res.string.vault_encrypted else Res.string.vault_plain)
    val art = stringResource(if (form.artwork) Res.string.vault_art else Res.string.vault_no_art)
    val plan = listOf(destination, protection, art).joinToString("\n")
    VaultSection(stringResource(Res.string.vault_versions))
    BackupToggle(form.artwork, Res.string.vault_include, "vaultArtwork", idle) { form.artwork = it }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
        StitchButton({ approve(VaultAction.Snapshot, plan, 0) }, Modifier.testTag("vaultSnapshot"), enabled = canWrite) {
            Text(stringResource(Res.string.vault_snapshot))
        }
        StitchOutlinedButton(history, Modifier.testTag("vaultHistory"), enabled = canRead) {
            Text(stringResource(Res.string.vault_history))
        }
    }
    VaultSection(stringResource(Res.string.vault_manual))
    Text(stringResource(Res.string.vault_sync_info))
    Text(stringResource(Res.string.vault_devices), style = MaterialTheme.typography.bodySmall, color = muted)
    StitchOutlinedButton(sync, Modifier.testTag("vaultSync"), enabled = canWrite) {
        Text(stringResource(Res.string.vault_compare))
    }
    if (originals != null) {
        Text(stringResource(Res.string.originals_explain), style = MaterialTheme.typography.bodySmall, color = muted)
        StitchOutlinedButton(originals, Modifier.testTag("vaultImages"), enabled = canWrite && form.encrypted) {
            Text(stringResource(Res.string.originals_compare))
        }
    }
    VaultSection(stringResource(Res.string.vault_schedule))
    Text(stringResource(Res.string.vault_schedule_info))
    if (statusFailed) {
        Text(stringResource(Res.string.vault_status_failed), color = MaterialTheme.colorScheme.error)
        StitchTextButton(retry, Modifier.testTag("vaultRetry"), enabled = idle) { Text(stringResource(Res.string.load_again)) }
    } else if (schedule == null) BusyBar(Modifier.fillMaxWidth())
    else {
        val running = schedule.hours > 0
        Text(if (running) stringResource(Res.string.vault_active, schedule.hours)
            else stringResource(Res.string.vault_inactive),
            Modifier.testTag("vaultStatus"), style = MaterialTheme.typography.titleMedium)
        schedule.lastMillis?.let { Text(stringResource(Res.string.vault_last, vaultDate(it))) }
        if (schedule.failed) Text(stringResource(Res.string.vault_last_failed), color = MaterialTheme.colorScheme.error)
        var hours by remember(schedule.hours) { mutableIntStateOf(schedule.hours.takeIf { it > 0 } ?: 24) }
        val durations = listOf(1, 6, 24, 168, 720)
        val choices = durations.map { choice ->
            SelectOption(stringResource(when (choice) {
                1 -> Res.string.vault_hour
                6 -> Res.string.vault_six
                24 -> Res.string.vault_day
                168 -> Res.string.vault_week
                else -> Res.string.snapshot_month
            }), "vaultHours-$choice", hours == choice)
        }
        StitchSelect(choices.first { it.checked }.label, "vaultHours", choices,
            Modifier.widthIn(max = 320.dp).fillMaxWidth(), field = true, enabled = idle,
            description = stringResource(Res.string.vault_schedule)) { hours = durations[it] }
        val consent = stringResource(Res.string.vault_consent, hours) + "\n" + plan
        StitchOutlinedButton({ approve(VaultAction.Schedule, consent, hours) },
            Modifier.testTag("vaultEnable"), enabled = canWrite) {
            Text(stringResource(Res.string.vault_enable))
        }
    }
    if (statusFailed || (schedule?.hours ?: 0) > 0) {
        val stop = stringResource(Res.string.vault_stop_info)
        StitchTextButton({ approve(VaultAction.Disable, stop, 0) }, Modifier.testTag("vaultDisable"), enabled = idle) {
            Text(stringResource(Res.string.vault_disable))
        }
    }
}
