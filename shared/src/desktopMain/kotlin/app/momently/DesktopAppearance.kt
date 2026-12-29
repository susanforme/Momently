package app.momently

import androidx.compose.runtime.Composable
import java.util.prefs.Preferences

internal object DesktopAppearance : AppearanceStore {
    private val preferences get() = Preferences.userRoot().node("app/momently")
    override fun read(): String? = preferences.get(AppearanceKey, null)
    override fun write(key: String) = preferences.put(AppearanceKey, key)
}

@Composable
internal actual fun rememberAppearanceStore(): AppearanceStore = DesktopAppearance
