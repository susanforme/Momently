package app.momently

import androidx.compose.runtime.*

internal enum class AppearanceMode(val key: String, val icon: Glyph) {
    System("system", Glyph.System), Light("light", Glyph.Sun), Dark("dark", Glyph.Moon);
    companion object {
        fun parse(key: String?) = entries.firstOrNull { it.key == key } ?: System
    }
}

internal const val AppearanceKey = "appearance.mode"

internal interface AppearanceStore {
    fun read(): String?
    fun write(key: String)
}

@Composable
internal expect fun rememberAppearanceStore(): AppearanceStore

@Stable
internal class AppearanceState(private val store: AppearanceStore) {
    var mode by mutableStateOf(AppearanceMode.parse(runCatching { store.read() }.getOrNull()))
        private set
    var temporary by mutableStateOf(false)
        private set

    fun select(next: AppearanceMode) {
        mode = next
        temporary = runCatching { store.write(next.key) }.isFailure
    }
}

internal val LocalAppearance = staticCompositionLocalOf<AppearanceState?> { null }

@Composable
internal fun rememberAppearance(): AppearanceState {
    val store = rememberAppearanceStore()
    return remember(store) { AppearanceState(store) }
}
