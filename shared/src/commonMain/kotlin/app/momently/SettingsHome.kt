package app.momently

import androidx.compose.runtime.staticCompositionLocalOf
import app.momently.media.LibraryBackup
import app.momently.media.ServerBinding
import app.momently.media.ServerManager
import app.momently.media.ServerProfile

internal enum class BackupShortcut { Versions, Open, Export, Local, Csv }

internal sealed interface SourceShortcut {
    data object Add : SourceShortcut
    data object Providers : SourceShortcut
    class Settings(val profile: ServerProfile) : SourceShortcut
    class Review(val profile: ServerProfile, val binding: ServerBinding? = null) : SourceShortcut
}

// One-shot navigation only. Never persist a private server identity in saved UI state.
internal class SettingsHome(val servers: ServerManager, val backup: LibraryBackup) {
    var backupShortcut: BackupShortcut? = null
    var sourceShortcut: SourceShortcut? = null

    fun review(profile: ServerProfile, binding: ServerBinding) {
        require(profile.id == binding.profileId)
        sourceShortcut = SourceShortcut.Review(profile, binding)
    }
}

internal val LocalSettingsHome = staticCompositionLocalOf<SettingsHome?> { null }
