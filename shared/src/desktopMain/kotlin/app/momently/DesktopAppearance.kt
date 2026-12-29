package app.momently

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import java.util.Locale
import java.util.prefs.Preferences

internal object DesktopAppearance : AppearanceStore {
    private val preferences get() = Preferences.userRoot().node("app/momently")
    override fun read(key: String): String? = preferences.get(key, null)
    override fun write(key: String, value: String) = preferences.put(key, value)
}

// Desktop has a single application window. Capture the device default before the
// first app override, including when switching from the loading view to the shell.
private val deviceLocale = Locale.getDefault()

@Composable
internal actual fun ProvideAppLanguage(language: String?, content: @Composable () -> Unit) {
    val locale = language?.let(Locale::forLanguageTag) ?: deviceLocale
    if (Locale.getDefault() != locale) Locale.setDefault(locale)
    CompositionLocalProvider(LocalAppLanguage provides locale.toLanguageTag(), content = content)
}

@Composable
internal actual fun rememberAppearanceStore(): AppearanceStore = DesktopAppearance
