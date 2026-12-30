package app.momently

import androidx.compose.runtime.Composable
import app.momently.media.LibraryBackup

@Composable
internal expect fun WorkingDirectorySettings(backup: LibraryBackup, enabled: Boolean)
