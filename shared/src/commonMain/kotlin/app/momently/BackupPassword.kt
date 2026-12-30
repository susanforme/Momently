package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.momently.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

internal fun CharSequence.validBackupPassword() =
    length in 10..256 && '\u0000' !in this

// Use an ephemeral state even on platforms where the text field normally survives recreation.
@Composable
internal fun rememberSecret(): TextFieldState {
    val state = remember { TextFieldState() }
    DisposableEffect(state) { onDispose { state.clearText() } }
    return state
}

@Composable
internal fun BackupSecret(
    state: TextFieldState, tag: String, label: StringResource, enabled: Boolean, invalid: Boolean = false,
) {
    OutlinedSecureTextField(state, Modifier.fillMaxWidth().testTag(tag), enabled = enabled,
        shape = PanelShape, colors = stitchFieldColors(),
        label = { Text(stringResource(label)) }, isError = invalid, textObfuscationMode = TextObfuscationMode.Hidden)
}

@Composable
internal fun BackupToggle(
    checked: Boolean, label: StringResource, tag: String, enabled: Boolean, change: (Boolean) -> Unit,
) {
    Row(Modifier.fillMaxWidth().testTag(tag)
        .toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = change)
        .heightIn(min = 48.dp), horizontalArrangement = Arrangement.spacedBy(Gap),
        verticalAlignment = Alignment.CenterVertically) {
        StitchCheckbox(checked, onCheckedChange = null, enabled = enabled)
        Text(stringResource(label), Modifier.weight(1f))
    }
}

@Composable
internal fun BackupPasswordDialog(
    unlock: Boolean,
    initiallyEncrypted: Boolean,
    busy: Boolean,
    failed: Boolean,
    dismiss: () -> Unit,
    destination: (@Composable () -> Unit)? = null,
    submit: (String?) -> Unit,
) {
    var encrypt by remember { mutableStateOf(unlock || initiallyEncrypted) }
    val password = rememberSecret()
    val confirmation = rememberSecret()
    val mismatch = !unlock && confirmation.text.isNotEmpty() && !password.text.contentEquals(confirmation.text)
    val valid = !encrypt || (password.text.validBackupPassword() &&
        (unlock || (confirmation.text.isNotEmpty() && !mismatch)))
    val scroll = rememberScrollState()
    val title = stringResource(if (unlock) Res.string.protection_unlock else Res.string.protection_title)
    Dialog(onDismissRequest = { if (!busy) dismiss() }) {
        StitchDialogSurface(Modifier.widthIn(max = 480.dp).fillMaxWidth().imePadding().semantics { paneTitle = title },
            shape = PanelShape) {
            Column(Modifier.verticalScroll(scroll).padding(Gutter), verticalArrangement = Arrangement.spacedBy(Gap)) {
                Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                destination?.invoke()
                if (!unlock) BackupToggle(encrypt, Res.string.protection_encrypt, "backupEncrypt", !busy) {
                    password.clearText()
                    confirmation.clearText()
                    encrypt = it
                }
                if (encrypt) {
                    Text(stringResource(if (unlock) Res.string.protection_unlock_hint else Res.string.protection_hint))
                    val invalid = password.text.isNotEmpty() && !password.text.validBackupPassword()
                    BackupSecret(password, "backupPassword", Res.string.protection_password, !busy, invalid)
                    if (invalid) Text(stringResource(Res.string.protection_size), color = MaterialTheme.colorScheme.error)
                    if (!unlock) {
                        BackupSecret(confirmation, "backupRepeat", Res.string.protection_repeat, !busy, mismatch)
                        if (mismatch) Text(stringResource(Res.string.protection_mismatch),
                            Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
                    }
                } else {
                    Text(stringResource(Res.string.backup_privacy), Modifier.testTag("backupPlainWarning")
                        .semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
                }
                if (busy) BusyBar(Modifier.fillMaxWidth())
                if (failed) {
                    Text(stringResource(Res.string.protection_failed), Modifier.testTag("backupUnlockFailed")
                        .semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
                }
                StitchButton({
                    val secret = password.text.toString().takeIf { encrypt }
                    password.clearText()
                    confirmation.clearText()
                    submit(secret)
                }, Modifier.testTag("backupProceed").fillMaxWidth().heightIn(min = 48.dp), enabled = valid && !busy) {
                    Text(stringResource(when {
                        unlock -> Res.string.protection_open
                        encrypt -> Res.string.protection_save
                        else -> Res.string.protection_plain
                    }))
                }
                StitchTextButton(dismiss, Modifier.testTag("backupDismiss").fillMaxWidth(), enabled = !busy) {
                    Text(stringResource(Res.string.cancel_label))
                }
            }
        }
    }
}
