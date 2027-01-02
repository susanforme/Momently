package app.momently

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

@Composable
internal fun ImportTabs(content: @Composable RowScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.stitchHorizontalScroll(rememberScrollState())) {
        Row(Modifier.selectableGroup().background(colors.surfaceContainerLow, PanelShape).padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp), content = content)
    }
}

@Composable
internal fun ImportTab(label: String, tag: String, selected: Boolean, enabled: Boolean, select: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.medium
    val active = if (selected) Modifier.shadow(1.dp, shape).background(colors.surfaceContainerLowest, shape)
        else Modifier
    val compact = LocalShellCompact.current
    Box(Modifier.testTag(tag).then(active).clip(shape).pointerHoverIcon(PointerIcon.Hand)
        .selectable(selected, enabled, role = Role.Tab, onClick = select)
        .heightIn(min = if (compact) 48.dp else 28.dp).padding(horizontal = if (compact) 8.dp else 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center) {
        Text(label, style = MaterialTheme.typography.labelMedium,
            color = if (selected) colors.onSurface else colors.onSurfaceVariant)
    }
}
