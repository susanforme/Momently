package app.momently

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toPainter
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import app.momently.data.servers.platformVault
import app.momently.data.verifyDesktopRecovery
import java.awt.CheckboxMenuItem
import java.awt.EventQueue
import java.awt.Image
import java.awt.MenuItem
import java.awt.PopupMenu
import java.awt.SystemTray
import java.awt.Taskbar
import java.awt.TrayIcon
import java.util.ResourceBundle
import javax.imageio.ImageIO

fun main() = application {
    val state = rememberMomentlyWindowState()
    val windowIcon = remember { appIcon.toPainter() }
    LaunchedEffect(Unit) {
        // Packaged macOS apps already have a native high-resolution Dock icon.
        if (useNativeMacFrame && System.getProperty("jpackage.app-path") == null && Taskbar.isTaskbarSupported()) {
            val taskbar = Taskbar.getTaskbar()
            if (taskbar.isSupported(Taskbar.Feature.ICON_IMAGE)) taskbar.iconImage = appIcon
        }
    }
    val vault = remember { platformVault() }
    var scheduled by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(true) }
    var tray by remember { mutableStateOf<BackgroundTray?>(null) }
    val requestClose: () -> Unit = {
        if (scheduled && tray?.keepRunning == true) visible = false else exitApplication()
    }
    Window(
        title = "Momently",
        icon = windowIcon,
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
        val location = remember { if (System.getenv("MOMENTLY_DATA_DIR") == null) DesktopLocation() else null }
        MomentlyWindow(state, requestClose) {
            val tools = remember(location) {
                RecoveryTools({ vault, settings, version, head ->
                    vault.verifyDesktopRecovery(settings, version, head)
                }, location?.let { it::rollback })
            }
            val pending = location?.status?.collectAsState()?.value?.pending
            val available = remember(tools, pending) {
                if (pending == null) tools else RecoveryTools(tools.verify, null)
            }
            CompositionLocalProvider(LocalDesktopMove provides location, LocalRecoveryTools provides available) {
                if (location != null) DesktopMoveNotice(location)
                LibraryHost(files = files, vault = vault, schedule = schedule) {
                    location?.open() ?: openDesktopLibrary()
                }
            }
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
        val size = system.trayIconSize
        val image = appIcon.getScaledInstance(size.width, size.height, Image.SCALE_SMOOTH)
        val icon = TrayIcon(image, "Momently", menu).apply {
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

private val appIcon by lazy {
    val resource = checkNotNull(BackgroundTray::class.java.getResource("Momently.png"))
    checkNotNull(ImageIO.read(resource))
}
