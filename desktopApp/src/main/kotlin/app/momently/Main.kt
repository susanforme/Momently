package app.momently

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.momently.data.openMediaLibrary

fun main() = application {
    Window(
        title = "Momently",
        onCloseRequest = ::exitApplication,
        state = rememberWindowState(width = 1160.dp, height = 760.dp),
    ) {
        LibraryHost(files = DesktopBackupFiles(window)) { openMediaLibrary() }
    }
}
