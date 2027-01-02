package app.momently

import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import java.awt.Dimension
import java.awt.event.MouseEvent

private val platform = when {
    System.getProperty("os.name").startsWith("Mac") -> DesktopPlatform.Mac
    System.getProperty("os.name").startsWith("Windows") -> DesktopPlatform.Windows
    else -> DesktopPlatform.Linux
}

val useNativeMacFrame: Boolean get() = platform == DesktopPlatform.Mac

@Composable
fun FrameWindowScope.MomentlyWindow(
    state: WindowState,
    close: () -> Unit,
    content: @Composable () -> Unit,
) {
    DisposableEffect(window) {
        window.minimumSize = Dimension(320, 440)
        if (useNativeMacFrame) {
            // Keep the decorated NSWindow and its native traffic lights. These are JDK macOS properties.
            window.rootPane.apply {
                putClientProperty("apple.awt.fullWindowContent", true)
                putClientProperty("apple.awt.transparentTitleBar", true)
                putClientProperty("apple.awt.windowTitleVisible", false)
            }
        }
        onDispose {}
    }
    if (platform == DesktopPlatform.Windows) WindowsFrame(window, state.placement)
    val toggle = {
        if (state.placement == WindowPlacement.Maximized) {
            state.placement = WindowPlacement.Floating
        } else {
            // A borderless Win32 frame may otherwise cover the taskbar on the active monitor.
            if (platform == DesktopPlatform.Windows) window.maximizedBounds = window.graphicsConfiguration.workArea()
            state.placement = WindowPlacement.Maximized
        }
    }
    val controls = DesktopWindowControls(
        platform, state.placement == WindowPlacement.Maximized,
        minimize = { state.isMinimized = true },
        toggleSize = toggle,
        close = close,
        dragArea = { modifier ->
            if (!useNativeMacFrame) {
                WindowDraggableArea(modifier.headerDoubleClick(toggle)) {}
            }
        },
    )
    CompositionLocalProvider(
        LocalDesktopWindow provides controls,
        LocalSystemReducedMotion provides rememberDesktopReducedMotion(window, platform),
        LocalArtworkDropTarget provides DesktopArtworkDrop,
        content = content,
    )
}

// Run before WindowDraggableArea so the second press cannot start a competing window move.
internal fun Modifier.headerDoubleClick(toggle: () -> Unit): Modifier = pointerInput(toggle) {
    awaitPointerEventScope {
        var previous: Long? = null
        var position = Offset.Zero
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.type != PointerEventType.Press) continue
            val click = event.changes.first()
            if (click.isConsumed || !event.buttons.isPrimaryPressed) {
                previous = null
                continue
            }
            // Respect the OS click interval and distance. Synthetic events have no AWT click count.
            val count = (event.nativeEvent as? MouseEvent)?.clickCount ?: 0
            val double = if (count > 0) count == 2 else previous?.let {
                click.uptimeMillis - it in 1..viewConfiguration.doubleTapTimeoutMillis &&
                    (click.position - position).getDistance() <= 4.dp.toPx()
            } == true
            if (double) {
                click.consume()
                previous = null
                toggle()
            } else {
                previous = click.uptimeMillis
                position = click.position
            }
        }
    }
}
