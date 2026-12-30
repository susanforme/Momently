package app.momently

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp

/** Keep Material's dismissal, keyboard navigation and pointer-relative placement for actions. */
@Composable
internal fun StitchMenu(
    expanded: Boolean, onDismissRequest: () -> Unit,
    offset: DpOffset = DpOffset.Zero, content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    DropdownMenu(
        expanded = expanded, onDismissRequest = onDismissRequest, offset = offset,
        modifier = Modifier.widthIn(min = 192.dp, max = 340.dp),
        shape = MaterialTheme.shapes.extraLarge, containerColor = colors.surfaceContainerLowest,
        border = BorderStroke(1.dp, colors.outlineVariant), tonalElevation = 0.dp, shadowElevation = 8.dp,
        content = content,
    )
}

@Composable
internal fun StitchMenuItem(
    text: @Composable () -> Unit, onClick: () -> Unit, modifier: Modifier = Modifier,
    leadingIcon: (@Composable () -> Unit)? = null, enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    val hover by source.collectIsHoveredAsState()
    val focus by source.collectIsFocusedAsState()
    val pressed by source.collectIsPressedAsState()
    val highlight = enabled && (hover || focus || pressed)
    val ink = when {
        !enabled -> colors.onSurface.copy(alpha = .38f)
        highlight -> colors.onSurface
        else -> colors.onSurfaceVariant
    }
    Row(
        modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 1.dp)
            .heightIn(min = if (LocalShellCompact.current) 48.dp else 32.dp)
            .clip(MaterialTheme.shapes.large)
            .background(if (highlight) colors.surfaceContainerLow else colors.surfaceContainerLowest)
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .clickable(source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(LocalContentColor provides ink) {
            leadingIcon?.invoke()
            Box(Modifier.weight(1f, fill = false)) { ProvideTextStyle(MaterialTheme.typography.bodyMedium, text) }
        }
    }
}
