package app.momently

import androidx.compose.runtime.Composable
import platform.Foundation.NSUserDefaults

private object IosAppearance : AppearanceStore {
    override fun read() = NSUserDefaults.standardUserDefaults.stringForKey(AppearanceKey)
    override fun write(key: String) {
        NSUserDefaults.standardUserDefaults.setObject(key, forKey = AppearanceKey)
    }
}

@Composable
internal actual fun rememberAppearanceStore(): AppearanceStore = IosAppearance
