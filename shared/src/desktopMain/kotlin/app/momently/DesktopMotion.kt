package app.momently

import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import java.awt.Toolkit
import java.awt.Window
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.beans.PropertyChangeListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext

// OpenJDK's XToolkit prefixes XSettings keys with "gnome.", regardless of desktop.
private const val X_ANIMATIONS = "gnome.Gtk/EnableAnimations"

internal fun reducedFromXSettings(enabled: Any?): Boolean? = when (enabled) {
    0, false -> true
    1, true -> false
    else -> null
}

private interface UserPreferences : StdCallLibrary {
    fun SystemParametersInfoW(action: Int, parameter: Int, value: IntByReference, flags: Int): Int
}

private fun windowsReducedMotion(): Boolean? {
    val enabled = IntByReference()
    val user32 = Native.load("user32", UserPreferences::class.java)
    // SPI_GETCLIENTAREAANIMATION reads a Win32 BOOL, with no write or broadcast flags.
    if (user32.SystemParametersInfoW(0x1042, 0, enabled, 0) == 0) return null
    return enabled.value == 0
}

private fun macReducedMotion(): Boolean? {
    // AppKit is loaded by the AWT window. NSWorkspace.shared is safe on a background thread.
    val runtime = NativeLibrary.getInstance("/usr/lib/libobjc.A.dylib")
    fun selector(name: String): Pointer = checkNotNull(
        runtime.getFunction("sel_registerName").invokePointer(arrayOf(name)),
    )
    val workspace = runtime.getFunction("objc_getClass").invokePointer(arrayOf("NSWorkspace")) ?: return null
    val reduceMotion = selector("accessibilityDisplayShouldReduceMotion")
    fun flag(function: String, target: Pointer) =
        (runtime.getFunction(function).invoke(Byte::class.javaPrimitiveType, arrayOf(target, reduceMotion)) as Byte) != 0.toByte()
    if (!flag("class_respondsToSelector", workspace)) return null
    val shared = runtime.getFunction("objc_msgSend").invokePointer(arrayOf(workspace, selector("sharedWorkspace")))
        ?: return null
    return flag("objc_msgSend", shared)
}

/** An unavailable setting is distinct from an explicit request for normal animation. */
internal fun desktopReducedMotion(platform: DesktopPlatform): Boolean? = try {
    when (platform) {
        DesktopPlatform.Linux -> reducedFromXSettings(Toolkit.getDefaultToolkit().getDesktopProperty(X_ANIMATIONS))
        DesktopPlatform.Mac -> macReducedMotion()
        DesktopPlatform.Windows -> windowsReducedMotion()
    }
} catch (_: LinkageError) {
    null
} catch (_: Exception) {
    null
}

@Composable
internal fun rememberDesktopReducedMotion(window: Window, platform: DesktopPlatform): Boolean? =
    produceState<Boolean?>(null, window, platform) {
        val refresh = Channel<Unit>(Channel.CONFLATED)
        val focus = object : WindowAdapter() {
            override fun windowGainedFocus(event: WindowEvent) {
                refresh.trySend(Unit)
            }
        }
        val changed = PropertyChangeListener { refresh.trySend(Unit) }
        val toolkit = window.toolkit.takeIf { platform == DesktopPlatform.Linux }
        window.addWindowFocusListener(focus)
        toolkit?.addPropertyChangeListener(X_ANIMATIONS, changed)
        try {
            refresh.trySend(Unit)
            for (event in refresh) {
                value = withContext(Dispatchers.IO) { desktopReducedMotion(platform) }
            }
        } finally {
            window.removeWindowFocusListener(focus)
            toolkit?.removePropertyChangeListener(X_ANIMATIONS, changed)
            refresh.close()
        }
    }.value
