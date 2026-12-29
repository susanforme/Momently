package app.momently

import androidx.compose.runtime.remember
import androidx.compose.ui.uikit.LocalUIViewController
import androidx.compose.ui.window.ComposeUIViewController
import app.momently.data.openMediaLibrary
import platform.UIKit.UIViewController

fun MainViewController(): UIViewController = ComposeUIViewController {
    val controller = LocalUIViewController.current
    val files = remember(controller) { IosBackupFiles(controller) }
    LibraryHost(files = files) { openMediaLibrary() }
}
