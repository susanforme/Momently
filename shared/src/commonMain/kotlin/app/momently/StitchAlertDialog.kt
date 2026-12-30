package app.momently

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Framing shared with editor dialogs that supply their own layout and focus handling. */
@Composable
internal fun StitchDialogSurface(
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.extraLarge,
    color: Color = MaterialTheme.colorScheme.surfaceContainerLowest,
    tonalElevation: Dp = 0.dp,
    content: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier,
        shape = shape,
        color = color,
        contentColor = colors.onSurface,
        border = BorderStroke(1.dp, colors.outlineVariant),
        tonalElevation = tonalElevation,
        content = content,
    )
}

/** Pass scrollBody = false for a bounded lazy list or a body that owns its scroll state. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StitchAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: @Composable () -> Unit,
    scrollBody: Boolean = true,
    shape: Shape = MaterialTheme.shapes.extraLarge,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLowest,
    textContentColor: Color = MaterialTheme.colorScheme.onSurface,
    tonalElevation: Dp = 0.dp,
) {
    val inset = if (LocalShellCompact.current) 16.dp else 24.dp
    // Keep the platform dialog window, focus trap, pane semantics and dismiss gestures.
    BasicAlertDialog(onDismissRequest = onDismissRequest, modifier = modifier) {
        StitchDialogSurface(Modifier.widthIn(max = 512.dp).fillMaxWidth().imePadding(), shape, containerColor, tonalElevation) {
            BoxWithConstraints(Modifier.padding(horizontal = inset)) {
                // Even with a landscape keyboard and wrapping actions, leave a viewport for the body.
                val verticalInset = minOf(inset, maxHeight * .05f)
                val gap = minOf(16.dp, maxHeight * .04f)
                val titleLimit = maxHeight * .22f
                val actionsLimit = maxHeight * .4f
                Column(
                    Modifier.fillMaxWidth().padding(vertical = verticalInset),
                    verticalArrangement = Arrangement.spacedBy(gap),
                ) {
                    if (title != null) {
                        Box(Modifier.fillMaxWidth().heightIn(max = titleLimit)
                            .verticalScroll(rememberScrollState()).semantics { heading() }) {
                            ProvideTextStyle(MaterialTheme.typography.titleLarge, title)
                        }
                    }
                    val scroll = if (scrollBody) Modifier.verticalScroll(rememberScrollState()) else Modifier
                    Box(Modifier.fillMaxWidth().weight(1f, fill = false).then(scroll)) {
                        CompositionLocalProvider(LocalContentColor provides textContentColor) {
                            ProvideTextStyle(MaterialTheme.typography.bodyMedium, text)
                        }
                    }
                    FlowRow(
                        Modifier.fillMaxWidth().heightIn(max = actionsLimit).verticalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        dismissButton?.invoke()
                        confirmButton()
                    }
                }
            }
        }
    }
}
