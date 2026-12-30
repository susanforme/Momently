package app.momently

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

@Composable
internal fun SettingsButton(
    caption: String, tag: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, filled: Boolean = false, small: Boolean = false,
    leading: (@Composable () -> Unit)? = null, trailing: (@Composable () -> Unit)? = null,
) {
    val compact = LocalShellCompact.current
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val hot = enabled && (hovered || pressed)
    val fill = when {
        filled -> if (hot) colors.primaryContainer else colors.primary
        pressed -> colors.surfaceVariant
        hot -> colors.surfaceContainerLow
        else -> colors.surfaceContainerLowest
    }
    val ink = when {
        !filled -> colors.onSurface
        hot -> colors.onPrimaryContainer
        else -> colors.onPrimary
    }
    val outline = when {
        focused -> Modifier.border(2.dp, if (filled) ink else colors.primary, shape)
        !filled -> Modifier.border(1.dp, colors.outlineVariant, shape)
        else -> Modifier
    }
    val width = if (trailing == null) modifier else modifier.width(IntrinsicSize.Max)
    Row(width.testTag(tag).pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
        .clickable(interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
        .alpha(if (enabled) 1f else .4f)
        .padding(vertical = if (!compact) 0.dp else if (small) 8.dp else 4.dp)
        .clip(shape).background(fill).then(outline)
        .heightIn(min = if (small) 32.dp else 40.dp)
        .padding(horizontal = if (small) 12.dp else 16.dp, vertical = if (small) 6.dp else 8.dp),
        horizontalArrangement = Arrangement.spacedBy(if (small) 4.dp else 8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically) {
        CompositionLocalProvider(LocalContentColor provides ink) {
            leading?.invoke()
            Text(caption, if (trailing == null) Modifier else Modifier.weight(1f, fill = false), color = ink,
                style = if (small) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge)
            trailing?.invoke()
        }
    }
}

@Composable
internal fun Modifier.settingsRowAction(enabled: Boolean = true, click: () -> Unit): Modifier {
    val interaction = remember { MutableInteractionSource() }
    return settingsRowFeedback(interaction, enabled, false)
        .clickable(interaction, indication = null, enabled = enabled, role = Role.Button, onClick = click)
}

@Composable
internal fun Modifier.settingsRowCheck(selected: Boolean, enabled: Boolean, change: (Boolean) -> Unit): Modifier {
    val interaction = remember { MutableInteractionSource() }
    return settingsRowFeedback(interaction, enabled, selected)
        .toggleable(selected, interaction, indication = null, enabled = enabled, role = Role.Checkbox, onValueChange = change)
}

@Composable
private fun Modifier.settingsRowFeedback(
    interaction: MutableInteractionSource, enabled: Boolean, selected: Boolean,
): Modifier {
    val colors = MaterialTheme.colorScheme
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val fill = when {
        selected || pressed -> colors.surfaceVariant
        enabled && (hovered || focused) -> colors.surfaceContainerLow
        else -> colors.surfaceContainerLowest
    }
    return pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
        .alpha(if (enabled) 1f else .4f).background(fill)
        .then(if (focused) Modifier.border(2.dp, colors.primary, MaterialTheme.shapes.small) else Modifier)
        .heightIn(min = 48.dp)
}
