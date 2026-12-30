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
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.momently.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun SettingsSection(
    title: StringResource, action: (@Composable () -> Unit)? = null, body: @Composable ColumnScope.() -> Unit,
) {
    val compact = LocalShellCompact.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = if (compact) 4.dp else 0.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(title), Modifier.weight(1f).semantics { heading() },
                style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.titleMedium,
                color = if (compact) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
            action?.invoke()
        }
        SettingsPanel(Modifier.fillMaxWidth()) { Column(content = body) }
    }
}

@Composable
internal fun SettingsAction(
    caption: String, tag: String, icon: Glyph? = null, filled: Boolean = false, enabled: Boolean = true,
    condensed: Boolean = false, click: () -> Unit,
) {
    val compact = LocalShellCompact.current
    val colors = MaterialTheme.colorScheme
    val active = if (filled) colors.onPrimary else colors.onSurface
    val ink = if (enabled) active else active.copy(alpha = .48f)
    val button = Modifier.testTag(tag).pointerHoverIcon(PointerIcon.Hand).clip(PanelShape)
        .then(if (filled) Modifier.background(colors.primary) else Modifier.border(1.dp, colors.outlineVariant, PanelShape))
    Row(button.clickable(enabled = enabled, role = Role.Button, onClick = click)
        .heightIn(min = if (!compact) 32.dp else if (condensed) 30.dp else 44.dp)
        .padding(horizontal = if (compact && condensed) 9.dp else 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) StitchIcon(icon, Modifier.size(16.dp), ink)
        Text(caption, color = ink, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
internal fun SettingsEntry(
    label: String, tag: String, detail: String? = null, glyph: Glyph? = null, enabled: Boolean = true, click: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val compact = LocalShellCompact.current
    Row(Modifier.fillMaxWidth().testTag(tag).pointerHoverIcon(PointerIcon.Hand)
        .clickable(enabled = enabled, role = Role.Button, onClick = click).heightIn(min = 48.dp)
        .padding(horizontal = if (compact) 14.dp else 16.dp, vertical = if (compact) 12.dp else 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (glyph != null && !compact) StitchIcon(glyph, Modifier.size(20.dp), colors.onSurfaceVariant)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.labelLarge)
            if (!detail.isNullOrEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        StitchIcon(Glyph.ChevronRight, Modifier.size(18.dp), colors.onSurfaceVariant)
    }
}

@Composable
internal fun SettingsSegments(
    title: String, options: List<Pair<String, String>>, selected: String,
    note: String? = null, enabled: Boolean = true, select: (String) -> Unit,
) {
    val compact = LocalShellCompact.current
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = if (compact) 14.dp else 16.dp,
        vertical = if (compact) 12.dp else 14.dp)) {
        val stack = maxWidth < (if (compact) 302.dp else 480.dp) * layoutFontScale
        val label = @Composable { Text(title, style = MaterialTheme.typography.labelLarge) }
        val controls = @Composable {
            FlowRow(Modifier.selectableGroup().semantics { contentDescription = title }
                .background(colors.surfaceContainerLow, PanelShape).padding(2.dp)) {
                options.forEach { (id, caption) ->
                    val active = selected == id
                    val shape = MaterialTheme.shapes.small
                    val button = if (active) Modifier.shadow(1.dp, shape).background(colors.surfaceContainerLowest)
                        else Modifier
                    Box(Modifier.testTag(id).clip(shape).pointerHoverIcon(PointerIcon.Hand)
                        .selectable(active, enabled = enabled, role = Role.RadioButton) { select(id) }
                        .heightIn(min = if (compact) 24.dp else 28.dp).then(button)
                        .padding(horizontal = if (compact) 10.dp else 12.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center) {
                        Text(caption, style = MaterialTheme.typography.labelMedium,
                            color = if (active) colors.onSurface else colors.onSurfaceVariant)
                    }
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (stack) {
                label()
                controls()
            } else Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Box(Modifier.weight(1f).padding(end = 8.dp)) { label() }
                controls()
            }
            if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
}
