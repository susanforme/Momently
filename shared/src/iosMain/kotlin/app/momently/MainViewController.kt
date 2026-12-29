package app.momently

import androidx.compose.ui.window.ComposeUIViewController
import app.momently.data.openMediaLibrary
import platform.UIKit.UIViewController

fun MainViewController(): UIViewController = ComposeUIViewController {
    LibraryHost { openMediaLibrary() }
}
