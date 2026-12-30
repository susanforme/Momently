package app.momently

import androidx.compose.runtime.Composable
import app.momently.media.LibraryBackup

// External document providers are export targets only. SQLite stays in the app sandbox.
@Composable
internal actual fun WorkingDirectorySettings(backup: LibraryBackup, enabled: Boolean) = Unit

@Composable
internal actual fun ArchiveLocation(backup: LibraryBackup, scheduled: Boolean) = Unit
