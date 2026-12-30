package app.momently

import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import java.awt.Dimension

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
    val toggle = {
        state.placement = if (state.placement == WindowPlacement.Maximized)
            WindowPlacement.Floating else WindowPlacement.Maximized
    }
    val controls = DesktopWindowControls(
        platform, state.placement == WindowPlacement.Maximized,
        minimize = { state.isMinimized = true },
        toggleSize = toggle,
        close = close,
        dragArea = { modifier ->
            if (!useNativeMacFrame) {
                // Observe double clicks without consuming the drag gesture.
                WindowDraggableArea(modifier.pointerInput(state) {
                    awaitPointerEventScope {
                        var previous = 0L
                        var position = androidx.compose.ui.geometry.Offset.Zero
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.type != PointerEventType.Press || !event.buttons.isPrimaryPressed) continue
                            val click = event.changes.first()
                            if (click.uptimeMillis - previous in 1..viewConfiguration.doubleTapTimeoutMillis &&
                                (click.position - position).getDistance() < viewConfiguration.touchSlop
                            ) {
                                toggle()
                                previous = 0L
                            } else previous = click.uptimeMillis
                            position = click.position
                        }
                    }
                }) {}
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
