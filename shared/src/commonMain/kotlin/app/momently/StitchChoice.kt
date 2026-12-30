package app.momently

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/** A single selection target. For a removable filter the close glyph shares the same action. */
@Composable
internal fun StitchChoice(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    removable: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    val interaction = remember { MutableInteractionSource() }
    val focus by interaction.collectIsFocusedAsState()
    val hover by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val active = enabled && (focus || hover || pressed)
    val fill = when {
        selected && active -> colors.surfaceContainerHighest
        enabled && focus -> colors.focusFill
        selected || pressed -> colors.surfaceVariant
        active -> colors.surfaceContainerLow
        else -> colors.surfaceContainerLowest
    }
    val ink = if (selected) colors.primary else colors.onSurfaceVariant
    val close = selected && removable && trailingIcon == null
    val compact = LocalShellCompact.current
    // Keep a 48 dp touch target while rendering the denser chip inside it.
    Box(modifier.pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
        .selectable(selected, interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
        .heightIn(min = if (compact) 48.dp else 36.dp).alpha(if (enabled) 1f else .4f),
        contentAlignment = Alignment.CenterStart) {
        // A horizontal shelf can measure its children with infinite width. Reserve the
        // trailing control only when present and let other labels take their natural width.
        val reserveEnd = close || trailingIcon != null
        val width = if (reserveEnd) Modifier.width(IntrinsicSize.Max) else Modifier
        Row(width.clip(shape).background(fill)
            .border(1.dp, if (selected) colors.primary else colors.outlineVariant, shape)
            .padding(start = 12.dp, end = if (close) 6.dp else 12.dp, top = 7.dp, bottom = 7.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            CompositionLocalProvider(LocalContentColor provides ink) {
                leadingIcon?.invoke()
                Box(if (reserveEnd) Modifier.weight(1f, fill = false) else Modifier) {
                    ProvideTextStyle(MaterialTheme.typography.labelMedium, label)
                }
                if (close) {
                    Box(if (active) Modifier.size(16.dp).background(colors.primary, MaterialTheme.shapes.extraSmall)
                        else Modifier.size(16.dp), contentAlignment = Alignment.Center) {
                        StitchIcon(Glyph.Close, Modifier.size(14.dp), if (active) colors.onPrimary else ink)
                    }
                } else trailingIcon?.invoke()
            }
        }
    }
}
