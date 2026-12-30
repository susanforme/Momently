package app.momently

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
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
    SettingsButton(caption, tag, click, enabled = enabled, filled = filled,
        small = condensed || !LocalShellCompact.current,
        leading = if (icon == null) null else ({ StitchIcon(icon, Modifier.size(16.dp)) }))
}

@Composable
internal fun SettingsEntry(
    label: String, tag: String, detail: String? = null, glyph: Glyph? = null, enabled: Boolean = true,
    trailing: Glyph = Glyph.ChevronRight, click: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val compact = LocalShellCompact.current
    Row(Modifier.fillMaxWidth().testTag(tag).settingsRowAction(enabled, click)
        .padding(horizontal = if (compact) 14.dp else 16.dp, vertical = if (compact) 12.dp else 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (glyph != null && !compact) StitchIcon(glyph, Modifier.size(20.dp), colors.onSurfaceVariant)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.labelLarge)
            if (!detail.isNullOrEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        StitchIcon(if (compact) trailing else Glyph.ChevronRight, Modifier.size(18.dp), colors.onSurfaceVariant)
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
        vertical = if (compact) 1.dp else 14.dp)) {
        val stack = maxWidth < (if (compact) 302.dp else 480.dp) * layoutFontScale
        val label = @Composable {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.labelLarge)
                if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
        val controls = @Composable {
            FlowRow(Modifier.selectableGroup().semantics { contentDescription = title }
                .settingsSegmentTrack(colors.surfaceContainerLow, compact)) {
                options.forEach { (id, caption) ->
                    SettingsSegment(id, caption, selected == id, enabled, small = true) { select(id) }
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
        }
    }
}

// Keep the compact 26 dp track inside the full hit area, including when captions wrap.
internal fun Modifier.settingsSegmentTrack(color: Color, compact: Boolean): Modifier = drawBehind {
    val inset = if (compact) 11.dp.toPx() else 0f
    drawRoundRect(color, Offset(0f, inset), Size(size.width, (size.height - 2 * inset).coerceAtLeast(0f)),
        CornerRadius(8.dp.toPx()))
}.padding(2.dp)

@Composable
internal fun SettingsSegment(
    tag: String, caption: String, active: Boolean, enabled: Boolean, small: Boolean = false, onClick: () -> Unit,
) {
    val compact = LocalShellCompact.current
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val background = when {
        pressed -> colors.surfaceVariant
        active -> colors.surfaceContainerLowest
        enabled && hovered -> colors.surfaceContainerHigh
        else -> androidx.compose.ui.graphics.Color.Transparent
    }
    Box(Modifier.testTag(tag).pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
        .selectable(active, interaction, indication = null, enabled = enabled, role = Role.RadioButton, onClick = onClick)
        .alpha(if (enabled) 1f else .4f)
        .heightIn(min = if (compact) 44.dp else if (small) 22.dp else 28.dp)
        .padding(vertical = if (compact) 11.dp else 0.dp)
        .then(if (active) Modifier.shadow(1.dp, shape) else Modifier)
        .clip(shape).background(background)
        .then(if (focused) Modifier.border(2.dp, colors.primary, shape) else Modifier)
        .padding(horizontal = if (compact || small) 10.dp else 12.dp, vertical = if (small) 3.dp else 4.dp),
        contentAlignment = Alignment.Center) {
        Text(caption, style = if (small) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium,
            color = if (active) colors.onSurface else colors.onSurfaceVariant)
    }
}
