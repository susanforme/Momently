package app.momently

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf

/** Device-owned settings. The host supplies the notice and folder picker, including permissions. */
interface DeviceSettings {
    @Composable fun UpdateNotice()
    @Composable fun DirectorySettings()
}

/** A host can supply these controls without replacing the common settings page or app entry point. */
val LocalDeviceSettings = staticCompositionLocalOf<DeviceSettings?> { null }
