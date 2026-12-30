package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import app.momently.media.ServerProfile
import app.momently.media.UnavailableLink
import app.momently.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun UnavailableLinkDialog(
    profile: ServerProfile,
    preview: UnavailableLink,
    keep: () -> Unit,
    retry: () -> Unit,
    unlink: () -> Unit,
) = key(preview) {
    var confirm by remember { mutableStateOf(false) }
    fun cancel() {
        if (confirm) confirm = false else keep()
    }
    StitchAlertDialog(
        scrollBody = false,
        onDismissRequest = ::cancel,
        title = {
            Text(stringResource(if (confirm) Res.string.link_unavailable_title_confirm else Res.string.link_unavailable_title))
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Gap)) {
                ProfileLabel(profile)
                BindingTitle(preview.binding)
                Text(stringResource(if (confirm) Res.string.link_unavailable_prompt else Res.string.link_unavailable_reason))
                if (!confirm) {
                    StitchOutlinedButton(retry, Modifier.testTag("unavailableRetry")) {
                        Text(stringResource(Res.string.link_unavailable_retry))
                    }
                    StitchTextButton({ confirm = true }, Modifier.testTag("unavailableRemove")) {
                        Text(stringResource(Res.string.link_unavailable_remove), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            if (confirm) {
                StitchButton(unlink, Modifier.testTag("unavailableConfirm"),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) {
                    Text(stringResource(Res.string.link_unavailable_confirm))
                }
            } else {
                StitchButton(keep, Modifier.testTag("unavailableKeep")) { Text(stringResource(Res.string.link_unavailable_keep)) }
            }
        },
        dismissButton = {
            if (confirm) StitchTextButton(::cancel, Modifier.testTag("unavailableCancel")) {
                Text(stringResource(Res.string.cancel_label))
            }
        },
    )
}
