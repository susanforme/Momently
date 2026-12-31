package app.momently

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// Resolved once per palette. Pages share the window's backdrop, even while scrolling.
internal class ThemeScene(
    val backdrop: @Composable (Modifier) -> Unit,
    val readingTint: Color,
    val rail: Color,
    val selected: Color,
    val accent: Color,
    val toolbar: Color,
    val compactToolbar: Color,
    val controlFill: Color,
    val posterRows: Arrangement.Vertical,
    val artworkShade: Color,
    val artworkStar: Color,
)

internal val LocalThemeScene = staticCompositionLocalOf<ThemeScene?> { null }

@Composable
internal fun pageColor(default: Color = MaterialTheme.colorScheme.surfaceContainerLowest): Color =
    if (LocalThemeScene.current == null) default else Color.Transparent

@Composable
internal fun Modifier.readingSurface(enabled: Boolean = true): Modifier {
    val scene = LocalThemeScene.current
    return if (enabled && scene != null) background(scene.readingTint) else this
}

@Composable
internal fun footerColor(): Color = LocalThemeScene.current?.controlFill ?: Color.Transparent

@Composable
internal fun toolbarColor(compact: Boolean): Color {
    val scene = LocalThemeScene.current ?: return Color.Transparent
    return if (compact) scene.compactToolbar else scene.toolbar
}

// Keep the underlying screen composed for focus restoration, without painting it
// through a full-window destination that shares the same backdrop.
@Composable
internal fun Modifier.behindPage(covered: Boolean): Modifier =
    if (covered && LocalThemeScene.current != null) drawWithContent { } else this

// The app and full-page dialogs each need one opaque window behind their content.
@Composable
internal fun PageSurface(
    modifier: Modifier,
    shape: Shape = RectangleShape,
    border: BorderStroke? = null,
    fullPage: Boolean = true,
    shadowElevation: Dp = 0.dp,
    color: Color = MaterialTheme.colorScheme.surfaceContainerLowest,
    content: @Composable () -> Unit,
) {
    val scene = LocalThemeScene.current.takeIf { fullPage }
    val background = if (scene == null) color else MaterialTheme.colorScheme.background
    Surface(modifier, shape, color = background, border = border, shadowElevation = shadowElevation) {
        Box(propagateMinConstraints = true) {
            scene?.backdrop?.invoke(Modifier.matchParentSize())
            content()
        }
    }
}

@Composable
internal fun posterSpacing(grid: Boolean, compact: Boolean, gap: Dp): Arrangement.Vertical =
    if (grid && !compact) LocalThemeScene.current?.posterRows ?: Arrangement.spacedBy(gap)
    else Arrangement.spacedBy(gap)
