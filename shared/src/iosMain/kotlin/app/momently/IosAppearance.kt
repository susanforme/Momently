package app.momently

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import platform.Foundation.NSUserDefaults

private object IosAppearance : AppearanceStore {
    override fun read(key: String) = NSUserDefaults.standardUserDefaults.stringForKey(key)
    override fun write(key: String, value: String) {
        val defaults = NSUserDefaults.standardUserDefaults
        if (key == UiLanguageKey) {
            // Set only this app's locale, and only on an explicit user action.
            when (LanguageChoice.parse(value)) {
                LanguageChoice.Chinese -> defaults.setObject(listOf("zh-Hans"), forKey = "AppleLanguages")
                LanguageChoice.English -> defaults.setObject(listOf("en"), forKey = "AppleLanguages")
                LanguageChoice.Follow -> defaults.removeObjectForKey("AppleLanguages")
            }
        }
        defaults.setObject(value, forKey = key)
    }
}

@Composable
internal actual fun ProvideAppLanguage(language: String?, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalAppLanguage provides language.orEmpty(), content = content)
}

@Composable
internal actual fun rememberAppearanceStore(): AppearanceStore = IosAppearance
