package app.momently

import androidx.compose.runtime.*

internal enum class AppearanceMode(val key: String, val icon: Glyph) {
    System("system", Glyph.System), Light("light", Glyph.Sun), Dark("dark", Glyph.Moon);
    companion object {
        fun parse(key: String?) = entries.firstOrNull { it.key == key } ?: System
    }
}

internal enum class ThemePalette(val key: String) {
    Stitch("stitch"), Sakura("sakura");

    companion object {
        fun parse(key: String?) = entries.firstOrNull { it.key == key } ?: Stitch
    }
}

private const val PaletteKey = "appearance.palette"
private const val ReducedMotionKey = "accessibility.reduceMotion"
private const val AppearanceKey = "appearance.mode"
internal const val UiLanguageKey = "language.ui"
private const val MetadataLanguageKey = "language.metadata"

internal enum class LanguageChoice(val key: String) {
    Follow("follow"), Chinese("zh"), English("en");

    val overrideTag: String? get() = key.takeUnless { this == Follow }

    companion object {
        fun parse(key: String?) = entries.firstOrNull { it.key == key } ?: Follow
    }
}

internal interface AppearanceStore {
    fun read(key: String): String?
    fun write(key: String, value: String)
}

@Composable
internal expect fun rememberAppearanceStore(): AppearanceStore

@Stable
internal class AppearanceState(internal val store: AppearanceStore) {
    val data = DataPreferences(store)
    val records = RecordDisplay(store)
    val matching = MatchPreferences(store)
    private fun saved(key: String) = runCatching { store.read(key) }.getOrNull()

    var mode by mutableStateOf(AppearanceMode.parse(saved(AppearanceKey)))
        private set
    var temporary by mutableStateOf(false)
        private set

    var palette by mutableStateOf(ThemePalette.parse(saved(PaletteKey)))
        private set
    var paletteTemporary by mutableStateOf(false)
        private set

    fun selectPalette(next: ThemePalette) {
        palette = next
        paletteTemporary = runCatching { store.write(PaletteKey, next.key) }.isFailure
    }

    var reducedMotion by mutableStateOf(saved(ReducedMotionKey) == "true")
        private set
    var motionTemporary by mutableStateOf(false)
        private set

    fun changeMotion(reduced: Boolean) {
        reducedMotion = reduced
        motionTemporary = runCatching { store.write(ReducedMotionKey, reduced.toString()) }.isFailure
    }

    var uiLanguage by mutableStateOf(LanguageChoice.parse(saved(UiLanguageKey)))
        private set
    var metadataLanguage by mutableStateOf(LanguageChoice.parse(saved(MetadataLanguageKey)))
        private set
    var uiTemporary by mutableStateOf(false)
        private set
    var metadataTemporary by mutableStateOf(false)
        private set

    fun selectUiLanguage(choice: LanguageChoice) {
        uiLanguage = choice
        uiTemporary = runCatching { store.write(UiLanguageKey, choice.key) }.isFailure
    }

    fun selectMetadataLanguage(choice: LanguageChoice) {
        metadataLanguage = choice
        metadataTemporary = runCatching { store.write(MetadataLanguageKey, choice.key) }.isFailure
    }

    fun select(next: AppearanceMode) {
        mode = next
        temporary = runCatching { store.write(AppearanceKey, next.key) }.isFailure
    }
}

internal val LocalAppearance = staticCompositionLocalOf<AppearanceState?> { null }

@Composable
internal fun rememberAppearance(): AppearanceState {
    val store = rememberAppearanceStore()
    return remember(store) { AppearanceState(store) }
}
