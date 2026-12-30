package app.momently

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.uikit.LocalUIViewController
import androidx.compose.ui.window.ComposeUIViewController
import app.momently.data.openMediaLibrary
import app.momently.data.servers.platformVault
import app.momently.media.VaultSchedule
import platform.UIKit.UIViewController

fun MainViewController(
    enableRefresh: () -> Unit,
    disableRefresh: () -> Unit,
    updateBackup: (IosBackupPlan) -> Unit,
): UIViewController = ComposeUIViewController {
    val controller = LocalUIViewController.current
    val files = remember(controller) { IosBackupFiles(controller) }
    val vault = remember { platformVault() }
    val schedule = remember {
        { enabled: Boolean -> if (enabled) enableRefresh() else disableRefresh() }
    }
    val backup = remember { { status: VaultSchedule -> updateBackup(IosBackupPlan(status)) } }
    CompositionLocalProvider(LocalVaultSchedule provides backup) {
        LibraryHost(files = files, vault = vault, schedule = schedule) { openMediaLibrary() }
    }
}
