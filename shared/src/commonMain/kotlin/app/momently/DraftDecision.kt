package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.momently.resources.*
import org.jetbrains.compose.resources.stringResource

// The parent keeps the draft and its scroll state while this prompt replaces the form.
@Composable
internal fun DraftDecision(question: String, action: String, edit: () -> Unit, confirm: () -> Unit) {
    val focus = remember { FocusRequester() }
    Column(
        Modifier.fillMaxWidth().onPreviewKeyEvent { event ->
            if (event.key != Key.Escape) return@onPreviewKeyEvent false
            if (event.type == KeyEventType.KeyUp) edit()
            true
        }.verticalScroll(rememberScrollState()).padding(Gutter),
        verticalArrangement = Arrangement.spacedBy(Gap),
    ) {
        Text(question, Modifier.testTag("draftQuestion").semantics {
            heading()
            liveRegion = LiveRegionMode.Polite
        }, style = MaterialTheme.typography.titleLarge)
        StitchButton(edit, Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRequester(focus).testTag("draftKeepEditing")) {
            Text(stringResource(Res.string.continue_edit))
        }
        StitchOutlinedButton(confirm, Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("draftConfirm")) {
            Text(action)
        }
        LaunchedEffect(Unit) { focus.requestFocus() }
    }
}
