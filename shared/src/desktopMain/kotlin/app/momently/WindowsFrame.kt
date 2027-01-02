package app.momently

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.window.WindowPlacement
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import java.awt.Frame
import java.awt.GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSPARENT
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.geom.RoundRectangle2D

private interface Dwm : StdCallLibrary {
    fun DwmSetWindowAttribute(hwnd: Pointer, attribute: Int, value: IntByReference, size: Int): Int
}

private const val WindowCornerPreference = 33
private const val DoNotRound = 1
private const val Round = 2

private fun Frame.nativeCorners(rounded: Boolean): Boolean = try {
    val preference = IntByReference(if (rounded) Round else DoNotRound)
    Native.load("dwmapi", Dwm::class.java)
        .DwmSetWindowAttribute(Native.getWindowPointer(this), WindowCornerPreference, preference, Int.SIZE_BYTES) == 0
} catch (_: LinkageError) {
    false
} catch (_: Exception) {
    false
}

@Composable
internal fun WindowsFrame(window: Frame, placement: WindowPlacement) {
    DisposableEffect(window, placement) {
        val rounded = placement == WindowPlacement.Floating
        if (window.nativeCorners(rounded) || !rounded ||
            !window.graphicsConfiguration.device.isWindowTranslucencySupported(PERPIXEL_TRANSPARENT)
        ) {
            onDispose {}
        } else {
            // Older Windows versions lack DWMWA_WINDOW_CORNER_PREFERENCE. Keep a single opaque surface.
            val listener = object : ComponentAdapter() {
                fun update() {
                    if (window.width > 0 && window.height > 0) {
                        window.shape = RoundRectangle2D.Double(
                            0.0, 0.0, window.width.toDouble(), window.height.toDouble(), 16.0, 16.0,
                        )
                    }
                }
                override fun componentResized(event: ComponentEvent) = update()
            }
            listener.update()
            window.addComponentListener(listener)
            onDispose {
                window.removeComponentListener(listener)
                window.shape = null
            }
        }
    }
}
