package app.momently

import androidx.compose.runtime.remember
import androidx.compose.ui.uikit.LocalUIViewController
import androidx.compose.ui.window.ComposeUIViewController
import app.momently.data.openMediaLibrary
import app.momently.data.servers.platformVault
import platform.UIKit.UIViewController

fun MainViewController(enableRefresh: () -> Unit, disableRefresh: () -> Unit): UIViewController = ComposeUIViewController {
    val controller = LocalUIViewController.current
    val files = remember(controller) { IosBackupFiles(controller) }
    val vault = remember { platformVault() }
    val schedule = remember {
        { enabled: Boolean -> if (enabled) enableRefresh() else disableRefresh() }
    }
    LibraryHost(files = files, vault = vault, schedule = schedule) { openMediaLibrary() }
}
