package app.momently

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.momently.resources.*
import org.jetbrains.compose.resources.stringResource

internal enum class FeedbackTone { Info, Success, Warning, Error }

internal class FeedbackAction(val label: String, val tag: String, val click: () -> Unit)

@Composable
private fun FeedbackIcon(tone: FeedbackTone, modifier: Modifier) {
    when (tone) {
        FeedbackTone.Info -> StitchIcon(Glyph.Info, modifier)
        FeedbackTone.Success -> StitchIcon(Glyph.Check, modifier.border(1.5.dp, LocalContentColor.current, CircleShape).padding(3.dp))
        FeedbackTone.Warning -> StitchIcon(Glyph.Refresh, modifier)
        FeedbackTone.Error -> StitchIcon(Glyph.Info, modifier.rotate(180f))
    }
}

@Composable
private fun FeedbackControls(
    actions: List<FeedbackAction>, dismiss: (() -> Unit)?, closeTag: String, enabled: Boolean,
    toast: Boolean, modifier: Modifier = Modifier, actionInk: Color = LocalContentColor.current,
) {
    val compact = LocalShellCompact.current
    val size = if (compact) 44.dp else if (toast) 28.dp else 32.dp
    val ink = LocalContentColor.current
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(if (toast) 8.dp else 4.dp, Alignment.End),
        itemVerticalAlignment = Alignment.CenterVertically) {
        actions.forEach { action ->
            Box(Modifier.testTag(action.tag).clip(MaterialTheme.shapes.extraSmall)
                .clickable(enabled = enabled, role = Role.Button, onClick = action.click)
                .sizeIn(minWidth = size, minHeight = size).padding(horizontal = 8.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center) {
                Text(action.label, style = MaterialTheme.typography.labelMedium, color = if (enabled) actionInk else actionInk.copy(alpha = .6f))
            }
        }
        if (dismiss != null) {
            val label = stringResource(Res.string.metadata_close)
            StitchIconButton(dismiss, Modifier.size(size).testTag(closeTag).semantics { contentDescription = label },
                enabled = enabled, colors = IconButtonDefaults.iconButtonColors(contentColor = ink.copy(alpha = .8f))) {
                StitchIcon(Glyph.Close, Modifier.size(if (toast) 16.dp else 18.dp))
            }
        }
    }
}

@Composable
internal fun StitchAlert(
    message: String, tone: FeedbackTone, modifier: Modifier = Modifier, title: String? = null,
    action: FeedbackAction? = null, dismiss: (() -> Unit)? = null, closeTag: String = "alertClose",
    enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    val background = when (tone) {
        FeedbackTone.Info -> colors.surfaceContainerLow
        FeedbackTone.Success -> colors.surfaceContainerLowest
        FeedbackTone.Warning -> colors.secondaryContainer
        FeedbackTone.Error -> colors.errorContainer
    }
    val ink = when (tone) {
        FeedbackTone.Warning -> colors.onSecondaryContainer
        FeedbackTone.Error -> colors.onErrorContainer
        else -> colors.onSurface
    }
    val accent = when (tone) {
        FeedbackTone.Info -> colors.tertiary
        FeedbackTone.Success -> colors.primary
        else -> ink
    }
    Surface(modifier.widthIn(max = 672.dp).fillMaxWidth().semantics(mergeDescendants = true) {
        liveRegion = if (tone == FeedbackTone.Error) LiveRegionMode.Assertive else LiveRegionMode.Polite
    }, shape = MaterialTheme.shapes.large, color = background, contentColor = ink,
        border = BorderStroke(1.dp, colors.outlineVariant)) {
        BoxWithConstraints(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            val controls = action != null || dismiss != null
            val stack = action != null && maxWidth < 360.dp * layoutFontScale
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CompositionLocalProvider(LocalContentColor provides accent) {
                        FeedbackIcon(tone, Modifier.padding(top = 2.dp).size(20.dp))
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        if (title != null) Text(title, style = MaterialTheme.typography.labelLarge)
                        Text(message, style = MaterialTheme.typography.bodySmall,
                            color = if (ink == colors.onSurface) colors.onSurfaceVariant else ink)
                    }
                    if (controls && !stack) FeedbackControls(listOfNotNull(action), dismiss, closeTag, enabled, false,
                        actionInk = accent)
                }
                if (stack) FeedbackControls(listOfNotNull(action), dismiss, closeTag, enabled, false,
                    Modifier.align(Alignment.End), actionInk = accent)
            }
        }
    }
}

@Composable
internal fun feedbackTimeout(millis: Long): Long =
    LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(
        millis, containsIcons = true, containsText = true, containsControls = true,
    ) ?: millis

@Composable
internal fun StitchToast(
    message: String, tone: FeedbackTone, tag: String, dismiss: () -> Unit,
    modifier: Modifier = Modifier, enabled: Boolean = true, actions: List<FeedbackAction> = emptyList(),
) {
    val colors = MaterialTheme.colorScheme
    val (background, ink) = when (tone) {
        FeedbackTone.Success -> colors.primary to colors.onPrimary
        FeedbackTone.Error -> colors.error to colors.onError
        FeedbackTone.Warning -> colors.secondaryContainer to colors.onSecondaryContainer
        FeedbackTone.Info -> colors.surfaceContainerLowest to colors.onSurface
    }
    val compact = LocalShellCompact.current
    Surface(modifier.widthIn(min = 300.dp, max = 448.dp).testTag(tag).semantics {
        liveRegion = if (tone == FeedbackTone.Error) LiveRegionMode.Assertive else LiveRegionMode.Polite
    }, color = background, contentColor = ink, shape = MaterialTheme.shapes.large, shadowElevation = 6.dp,
        border = if (tone == FeedbackTone.Info) BorderStroke(1.dp, colors.outlineVariant) else null) {
        BoxWithConstraints(Modifier.padding(horizontal = 16.dp, vertical = if (compact) 6.dp else 12.dp)) {
            val threshold = if (actions.size > 1) 310.dp else 250.dp
            val stack = maxWidth < threshold * layoutFontScale
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Row(Modifier.weight(1f, fill = false), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FeedbackIcon(tone, Modifier.size(18.dp))
                        Text(message, style = MaterialTheme.typography.bodyMedium, maxLines = if (stack) 3 else 2,
                            overflow = TextOverflow.Ellipsis)
                    }
                    if (!stack) FeedbackControls(actions, dismiss, tag + "Close", enabled, true)
                }
                if (stack) FeedbackControls(actions, dismiss, tag + "Close", enabled, true, Modifier.align(Alignment.End))
            }
        }
    }
}

@Composable
internal fun StitchConfirmation(
    confirm: FeedbackAction, dismiss: () -> Unit, title: String? = null,
    enabled: Boolean = true, busy: Boolean = false, cancelTag: String = "cancelConfirmation",
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    StitchAlertDialog(
        scrollBody = false,
        onDismissRequest = { if (!busy) dismiss() },
        modifier = Modifier.testTag(confirm.tag + "Dialog"),
        shape = MaterialTheme.shapes.extraLarge,
        containerColor = colors.surfaceContainerLowest, textContentColor = colors.onSurface,
        tonalElevation = 0.dp,
        title = if (title == null) null else ({ Text(title, style = MaterialTheme.typography.titleLarge) }),
        text = { Column(Modifier.fillMaxWidth().stitchVerticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp), content = content) },
        confirmButton = {
            StitchButton(confirm.click, Modifier.testTag(confirm.tag), enabled = enabled && !busy,
                shape = MaterialTheme.shapes.small) { Text(confirm.label) }
        },
        dismissButton = {
            StitchOutlinedButton(dismiss, Modifier.testTag(cancelTag), enabled = !busy,
                border = BorderStroke(1.dp, colors.outlineVariant), shape = MaterialTheme.shapes.small) {
                Text(stringResource(Res.string.cancel_label))
            }
        },
    )
}
