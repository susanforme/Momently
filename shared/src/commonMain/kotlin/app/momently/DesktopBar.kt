package app.momently

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.momently.resources.*
import org.jetbrains.compose.resources.stringResource

// DesktopWindowHeaders uses a 32 dp field centered in a 48 dp window bar.
internal val WindowSearchHeight = 32.dp
private val WindowSearchInset = 8.dp

internal fun windowSearchWidth(width: Dp, mac: Boolean, expanded: Boolean = false): Dp {
    val reserve = if (mac) 212.dp else 158.dp
    return (width - reserve * 2).coerceIn(40.dp, if (expanded) 576.dp else 448.dp)
}

internal enum class DesktopPlatform { Linux, Windows, Mac }

internal class DesktopWindowControls(
    val platform: DesktopPlatform,
    val maximized: Boolean,
    val minimize: () -> Unit,
    val toggleSize: () -> Unit,
    val close: () -> Unit,
    val dragArea: @Composable (Modifier) -> Unit,
)

internal val LocalDesktopWindow = staticCompositionLocalOf<DesktopWindowControls?> { null }

@Composable
internal fun DesktopBar(page: ShellPage, search: (() -> Unit)?) {
    val controls = LocalDesktopWindow.current
    val mac = controls?.platform == DesktopPlatform.Mac
    val windows = controls?.platform == DesktopPlatform.Windows
    val colors = MaterialTheme.colorScheme
    val base = colors.surfaceContainerLowest
    val background = if (windows) Modifier.background(Brush.horizontalGradient(listOf(
        lerp(base, colors.tertiary, .08f), base, lerp(base, colors.secondary, .06f),
    ))) else Modifier.background(base)
    BoxWithConstraints(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .then(background).testTag("windowHeader"), contentAlignment = Alignment.Center) {
        // Keep the drag target behind interactive children so a search click cannot move the window.
        controls?.dragArea?.invoke(Modifier.matchParentSize())
        val width = maxWidth
        val narrow = width < 540.dp
        val left = when {
            mac -> 92.dp // Native NSWindow controls occupy the leading edge of the content area.
            narrow -> 12.dp
            else -> 24.dp
        }
        val right = if (windows) 0.dp else 16.dp
        val session = LocalLibrarySearch.current
        val fieldWidth = windowSearchWidth(width, mac, expanded = session?.visible == true)
        if (width >= 400.dp) {
            Text("Momently", Modifier.align(Alignment.CenterStart).padding(start = left),
                style = MaterialTheme.typography.headlineMedium, maxLines = 1)
        }
        if (search != null) {
            val field = if (narrow) {
                val end = when {
                    mac && width < 400.dp -> 20.dp
                    mac -> 16.dp
                    controls != null -> 152.dp
                    else -> 16.dp
                }
                Modifier.align(Alignment.CenterEnd).padding(end = end).width(40.dp)
            } else Modifier.width(fieldWidth)
            val insetField = field.padding(vertical = WindowSearchInset)
            if (session != null && !LocalShellCompact.current) {
                GlobalSearchInput(session, insetField.testTag("librarySearch"), desktop = true, mac = mac)
            } else SearchLauncher(insetField, search, session?.visible == true, mac, narrow)
        }
        if (controls != null && !mac) {
            Row(Modifier.align(Alignment.CenterEnd).padding(end = right),
                horizontalArrangement = Arrangement.spacedBy(if (windows) 0.dp else 8.dp)) {
                WindowButton(windows, Glyph.Minimize, stringResource(Res.string.window_minimize), controls.minimize)
                WindowButton(windows, if (controls.maximized) Glyph.Restore else Glyph.Maximize,
                    stringResource(if (controls.maximized) Res.string.window_restore else Res.string.window_maximize),
                    controls.toggleSize)
                WindowButton(windows, Glyph.Close, stringResource(Res.string.window_close), controls.close)
            }
        }
    }
}

@Composable
private fun SearchLauncher(modifier: Modifier, search: () -> Unit, active: Boolean, mac: Boolean, narrow: Boolean) {
    val colors = MaterialTheme.colorScheme
    val label = stringResource(Res.string.library_search)
    val shape = MaterialTheme.shapes.large
    Row(modifier.clip(shape).background(if (active) colors.surfaceContainerLowest else colors.surfaceContainerLow)
        .then(if (active) Modifier.border(1.dp, colors.outlineVariant, shape) else Modifier)
        .testTag("librarySearch").semantics { contentDescription = label }
        .clickable(role = Role.Button, onClick = search).heightIn(min = WindowSearchHeight)
        .padding(horizontal = if (narrow) 4.dp else 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically) {
        StitchIcon(Glyph.Search, Modifier.size(18.dp), colors.onSurfaceVariant)
        if (!narrow) {
            Text(stringResource(Res.string.window_search), Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            SearchShortcut(mac)
        }
    }
}

@Composable
internal fun SearchShortcut(mac: Boolean) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.extraSmall
    Text(if (mac) "⌘K" else "Ctrl K",
        Modifier.background(colors.surfaceContainerLowest, shape)
            .border(1.dp, colors.outlineVariant, shape)
            .padding(horizontal = 7.dp, vertical = 3.dp),
        style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace,
        color = colors.onSurfaceVariant, maxLines = 1)
}

@Composable
private fun WindowButton(windows: Boolean, glyph: Glyph, label: String, action: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val hover by interaction.collectIsHoveredAsState()
    val close = windows && glyph == Glyph.Close && hover
    val bg = when {
        close -> colors.error
        windows && !hover -> Color.Transparent
        !windows && hover -> colors.surfaceContainerHigh
        else -> colors.surfaceContainerLow
    }
    val target = if (windows) Modifier.size(44.dp, 48.dp) else Modifier.size(28.dp).clip(CircleShape)
    Box(target.background(bg).testTag("window" + glyph.name).semantics { contentDescription = label }
        .clickable(interaction, indication = ripple(), role = Role.Button, onClick = action),
        contentAlignment = Alignment.Center) {
        StitchIcon(glyph, Modifier.size(if (windows) 16.dp else 15.dp),
            if (close) colors.onError else colors.onSurfaceVariant)
    }
}
