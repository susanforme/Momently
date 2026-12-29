package app.momently

import androidx.compose.ui.window.ComposeUIViewController
import app.momently.data.openMovieLibrary
import platform.UIKit.UIViewController

fun MainViewController(): UIViewController = ComposeUIViewController {
    LibraryHost { openMovieLibrary() }
}
