package app.momently

import androidx.compose.runtime.staticCompositionLocalOf
import app.momently.media.BackupSummary
import app.momently.media.BackupVault
import app.momently.media.VaultSettings
import app.momently.media.VaultVersion

/** Bound to the opened library. Testing a version never grants permission to schedule a switch. */
class RecoveryTools(
    val verify: suspend (BackupVault, VaultSettings, VaultVersion, String) -> BackupSummary,
    val schedule: (suspend (BackupVault, VaultSettings, VaultVersion, String) -> Unit)?,
)

val LocalRecoveryTools = staticCompositionLocalOf<RecoveryTools?> { null }
