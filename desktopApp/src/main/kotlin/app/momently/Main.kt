package app.momently

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.momently.data.openMediaLibrary
import app.momently.data.servers.platformVault
import java.awt.CheckboxMenuItem
import java.awt.Color
import java.awt.EventQueue
import java.awt.MenuItem
import java.awt.PopupMenu
import java.awt.RenderingHints
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.image.BufferedImage
import java.util.ResourceBundle

fun main() = application {
    val state = rememberWindowState(width = 1160.dp, height = 760.dp)
    val vault = remember { platformVault() }
    var scheduled by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(true) }
    var tray by remember { mutableStateOf<BackgroundTray?>(null) }
    val requestClose: () -> Unit = {
        if (scheduled && tray?.keepRunning == true) visible = false else exitApplication()
    }
    Window(
        title = "Momently",
        onCloseRequest = requestClose,
        undecorated = !useNativeMacFrame,
        visible = visible,
        state = state,
    ) {
        DisposableEffect(scheduled, window) {
            val installed = if (scheduled) installTray(
                open = {
                    visible = true
                    state.isMinimized = false
                    EventQueue.invokeLater { window.toFront() }
                },
                quit = { exitApplication() },
            ) else null
            tray = installed
            if (installed == null) visible = true
            onDispose { installed?.remove() }
        }
        val files = remember(window) { DesktopBackupFiles(window) }
        val schedule = remember { { enabled: Boolean -> scheduled = enabled } }
        MomentlyWindow(state, requestClose) {
            LibraryHost(files = files, vault = vault, schedule = schedule) { openMediaLibrary() }
        }
    }
}

// A successful tray registration and explicit opt-in are both required before hiding the window.
private class BackgroundTray(
    private val system: SystemTray,
    private val icon: TrayIcon,
    private val keep: CheckboxMenuItem,
) {
    val keepRunning: Boolean get() = keep.state && icon in system.trayIcons
    fun remove() = system.remove(icon)
}

private fun installTray(open: () -> Unit, quit: () -> Unit): BackgroundTray? {
    if (!SystemTray.isSupported()) return null
    return try {
        val system = SystemTray.getSystemTray()
        val labels = ResourceBundle.getBundle("app.momently.TrayLabels")
        val keep = CheckboxMenuItem(labels.getString("keep"), false)
        keep.addItemListener { if (!keep.state) open() }
        val menu = PopupMenu().apply {
            add(MenuItem(labels.getString("open")).apply { addActionListener { open() } })
            add(keep)
            addSeparator()
            add(MenuItem(labels.getString("quit")).apply { addActionListener { quit() } })
        }
        val icon = TrayIcon(trayImage(), "Momently", menu).apply {
            isImageAutoSize = true
            addActionListener { open() }
        }
        system.add(icon)
        BackgroundTray(system, icon, keep)
    } catch (_: Exception) {
        // Some Linux shells advertise tray support but reject the icon at registration.
        null
    }
}

private fun trayImage() = BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB).apply {
    val graphics = createGraphics()
    try {
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        graphics.color = Color(0x18181B)
        graphics.fillRoundRect(1, 1, 62, 62, 20, 20)
        graphics.color = Color.WHITE
        graphics.stroke = java.awt.BasicStroke(7f, java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND)
        graphics.drawPolyline(intArrayOf(15, 15, 32, 49, 49), intArrayOf(47, 17, 36, 17, 47), 5)
    } finally {
        graphics.dispose()
    }
}
