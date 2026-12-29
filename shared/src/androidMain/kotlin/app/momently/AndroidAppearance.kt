package app.momently

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

@Composable
internal actual fun rememberAppearanceStore(): AppearanceStore {
    val context = LocalContext.current.applicationContext
    return remember(context) {
        object : AppearanceStore {
            private val prefs get() = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
            override fun read(): String? = prefs.getString(AppearanceKey, null)
            override fun write(key: String) = prefs.edit().putString(AppearanceKey, key).apply()
        }
    }
}
