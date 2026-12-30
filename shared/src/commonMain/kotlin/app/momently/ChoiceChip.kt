package app.momently

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

// One state layer for mouse, keyboard and touch. Keep the selected fill visible.
@Composable
internal fun Modifier.controlInput(
    shape: Shape, enabled: Boolean, accent: Color, selected: Boolean? = null,
    role: Role = Role.Button, onClick: () -> Unit,
): Modifier {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    val pressed by source.collectIsPressedAsState()
    val opacity = when {
        !enabled -> 0f
        pressed -> .14f
        hovered -> .08f
        else -> 0f
    }
    val input = if (selected == null) Modifier.clickable(source, null, enabled, role = role, onClick = onClick)
        else Modifier.selectable(selected, source, null, enabled, role, onClick)
    return this.clip(shape)
        .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
        .then(if (enabled && focused) Modifier.border(2.dp, accent, shape) else Modifier)
        .drawWithContent {
            drawContent()
            if (opacity > 0f) drawRect(accent.copy(alpha = opacity))
        }.then(input)
}

@Composable
internal fun ChoiceChip(
    selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, leadingIcon: (@Composable () -> Unit)? = null, shape: Shape = CircleShape,
    selectedContainerColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    selectedLabelColor: Color = MaterialTheme.colorScheme.onSecondaryContainer,
) {
    val colors = MaterialTheme.colorScheme
    val ink = when {
        !enabled -> colors.onSurface.copy(alpha = .4f)
        selected -> selectedLabelColor
        else -> colors.onSurfaceVariant
    }
    val background = when {
        !selected -> Modifier.border(1.dp, colors.outlineVariant, shape)
        enabled -> Modifier.background(selectedContainerColor, shape)
        else -> Modifier.background(colors.surfaceContainerHigh, shape)
    }
    Row(modifier.minimumInteractiveComponentSize().then(background)
        .controlInput(shape, enabled, if (selected) ink else colors.primary, selected, Role.Checkbox, onClick)
        .heightIn(min = 32.dp).padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        CompositionLocalProvider(LocalContentColor provides ink) {
            leadingIcon?.invoke()
            ProvideTextStyle(MaterialTheme.typography.labelLarge, label)
        }
    }
}
