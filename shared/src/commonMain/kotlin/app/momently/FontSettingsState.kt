package app.momently

import androidx.compose.material3.Typography
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.isSpecified
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class AppFont { Stitch, System, Serif, Monospace, Imported }
internal enum class FontProblem { Load, Import, Remove, Preference }

internal val LocalFonts = staticCompositionLocalOf<FontSettingsState?> { null }
private const val PreferenceKey = "appearance.type"
internal val fontSizes = listOf(90, 100, 110, 120, 130, 150)

// Use this estimate for layout breakpoints only. Android's sp conversion can be nonlinear.
internal val layoutFontScale: Float
    @Composable get() = LocalDensity.current.fontScale * ((LocalFonts.current?.percent ?: 100) / 100f)

@Composable
internal fun rememberFontSettings(store: AppearanceStore, files: FontFiles): FontSettingsState {
    val scope = rememberCoroutineScope()
    val fonts = remember(store, files, scope) { FontSettingsState(store, files, scope) }
    LaunchedEffect(fonts) {
        if (fonts.family == AppFont.Imported) fonts.loadIfNeeded()
    }
    return fonts
}

@Stable
internal class FontSettingsState(
    private val store: AppearanceStore,
    private val files: FontFiles,
    private val scope: CoroutineScope,
) {
    private val saved = runCatching { store.read(PreferenceKey) }.getOrNull().orEmpty()
    var family by mutableStateOf(AppFont.entries.find { it.name == saved.substringBefore('/') } ?: AppFont.Stitch)
        private set
    var percent by mutableIntStateOf(saved.substringAfter('/').toIntOrNull()?.takeIf { it in fontSizes } ?: 100)
        private set
    var custom by mutableStateOf<FontFamily?>(null)
        private set
    var hasFile by mutableStateOf(family == AppFont.Imported)
        private set
    var problem by mutableStateOf<FontProblem?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    private var inspected = false

    fun resolvedFamily(): FontFamily? = when (family) {
        AppFont.Stitch -> null
        AppFont.System -> FontFamily.Default
        AppFont.Serif -> FontFamily.Serif
        AppFont.Monospace -> FontFamily.Monospace
        AppFont.Imported -> custom
    }

    fun select(family: AppFont) {
        if (busy || (family == AppFont.Imported && custom == null)) return
        this.family = family
        persist()
    }

    fun resize(percent: Int) {
        if (busy || percent !in fontSizes) return
        this.percent = percent
        persist()
    }

    fun reset() {
        if (busy) return
        family = AppFont.Stitch
        percent = 100
        persist()
    }

    private fun persist() {
        problem = try {
            store.write(PreferenceKey, "${family.name}/$percent")
            null
        } catch (_: Exception) {
            FontProblem.Preference
        }
    }

    private fun task(failure: FontProblem, work: suspend () -> Unit) {
        if (busy) return
        busy = true
        val previous = problem
        if (failure != FontProblem.Import) problem = null
        scope.launch {
            try {
                work()
                if (previous == FontProblem.Preference && failure == FontProblem.Load) persist()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                problem = failure
            } finally {
                busy = false
            }
        }
    }

    private suspend fun decode(bytes: ByteArray) = withContext(Dispatchers.Default) {
        require(bytes.size in 1..MAX_FONT_BYTES)
        importedFontFamily(bytes)
    }

    fun loadIfNeeded() {
        if (inspected || busy) return
        task(FontProblem.Load) {
            // A read failure may mean a damaged private copy, not an empty slot.
            hasFile = true
            val bytes = files.readFont()
            hasFile = bytes != null
            if (bytes != null) custom = decode(bytes)
            else if (family == AppFont.Imported) error("Missing font")
            inspected = true
        }
    }

    fun retry() {
        if (busy) return
        when (problem) {
            FontProblem.Load -> loadIfNeeded()
            FontProblem.Preference -> persist()
            else -> Unit
        }
    }

    fun importFile() = task(FontProblem.Import) {
        val bytes = files.openFont() ?: return@task
        val verified = decode(bytes)
        // Keep the active family and previous original until the replacement succeeds.
        files.replaceFont(bytes)
        custom = verified
        hasFile = true
        inspected = true
        family = AppFont.Imported
        persist()
    }

    fun removeFile() = task(FontProblem.Remove) {
        files.removeFont()
        custom = null
        hasFile = false
        inspected = true
        if (family == AppFont.Imported) family = AppFont.Stitch
        persist()
    }
}

// Scale sp tokens before platform conversion. Never change display density or fixed touch targets.
internal fun Typography.adjustText(family: FontFamily?, percent: Int): Typography {
    if (family == null && percent == 100) return this
    val factor = percent / 100f
    fun TextUnit.scaled() = if (isSpecified && isSp) this * factor else this
    fun TextStyle.adjust() = copy(
        fontFamily = family ?: fontFamily,
        fontSize = fontSize.scaled(), lineHeight = lineHeight.scaled(), letterSpacing = letterSpacing.scaled(),
    )
    return Typography(
        displayLarge = displayLarge.adjust(), displayMedium = displayMedium.adjust(), displaySmall = displaySmall.adjust(),
        headlineLarge = headlineLarge.adjust(), headlineMedium = headlineMedium.adjust(), headlineSmall = headlineSmall.adjust(),
        titleLarge = titleLarge.adjust(), titleMedium = titleMedium.adjust(), titleSmall = titleSmall.adjust(),
        bodyLarge = bodyLarge.adjust(), bodyMedium = bodyMedium.adjust(), bodySmall = bodySmall.adjust(),
        labelLarge = labelLarge.adjust(), labelMedium = labelMedium.adjust(), labelSmall = labelSmall.adjust(),
    )
}
