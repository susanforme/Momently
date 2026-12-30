package app.momently

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

@Composable
internal fun StitchIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: IconButtonColors? = null,
    content: @Composable () -> Unit,
) {
    StitchIconControl(modifier, enabled, colors, null, onClick, content)
}

@Composable
internal fun StitchIconToggleButton(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    StitchIconControl(modifier, enabled, null, checked, { onCheckedChange(!checked) }, content)
}

@Composable
private fun StitchIconControl(
    modifier: Modifier, enabled: Boolean, colors: IconButtonColors?, checked: Boolean?,
    onClick: () -> Unit, content: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val palette = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    val active = enabled && (hovered || focused || pressed)
    val ink = when {
        colors != null -> colors.contentColor
        active || checked == true -> palette.onSurface
        else -> palette.onSurfaceVariant
    }
    val fill = when {
        active && colors != null -> ink.copy(alpha = if (pressed) .18f else .1f)
        enabled && pressed -> palette.surfaceContainerHigh
        checked == true -> palette.surfaceContainer
        active -> palette.surfaceContainerLow
        else -> colors?.containerColor ?: Color.Transparent
    }
    val action = if (checked == null) {
        Modifier.clickable(interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
    } else {
        Modifier.toggleable(checked, interaction, indication = null, enabled = enabled, role = Role.Checkbox) { onClick() }
    }
    // The compact touch target extends beyond the 40 dp visual control.
    Box(
        modifier.size(if (LocalShellCompact.current) 48.dp else 40.dp)
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .then(action).alpha(if (enabled) 1f else .4f),
        contentAlignment = Alignment.Center,
    ) {
        val ring = if (focused && enabled) Modifier.border(2.dp, colors?.contentColor ?: palette.primary, shape)
            else Modifier
        Box(Modifier.size(40.dp).background(fill, shape).then(ring), contentAlignment = Alignment.Center) {
            CompositionLocalProvider(LocalContentColor provides ink, content = content)
        }
    }
}
