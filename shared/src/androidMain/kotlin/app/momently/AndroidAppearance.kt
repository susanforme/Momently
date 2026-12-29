package app.momently

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import java.util.Locale

@Composable
internal actual fun rememberAppearanceStore(): AppearanceStore {
    val context = LocalContext.current.applicationContext
    return remember(context) {
        object : AppearanceStore {
            private val prefs get() = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
            override fun read(key: String): String? = prefs.getString(key, null)
            override fun write(key: String, value: String) = prefs.edit().putString(key, value).apply()
        }
    }
}

@Composable
internal actual fun ProvideAppLanguage(language: String?, content: @Composable () -> Unit) {
    val base = LocalContext.current
    val configuration = LocalConfiguration.current
    val locale = language?.let(Locale::forLanguageTag) ?: configuration.locales[0] ?: Locale.getDefault()
    if (Locale.getDefault() != locale) Locale.setDefault(locale)
    val localized = remember(configuration, locale) {
        Configuration(configuration).apply { setLocale(locale) }
    }
    // Retain the activity in the context chain for dialogs, system bars and launchers.
    val context = remember(base, localized) {
        object : ContextWrapper(base) {
            private val localizedResources = base.createConfigurationContext(localized).resources
            override fun getResources(): Resources = localizedResources
        }
    }
    CompositionLocalProvider(
        LocalAppLanguage provides locale.toLanguageTag(),
        LocalConfiguration provides localized,
        LocalContext provides context,
        content = content,
    )
}
