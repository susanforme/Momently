package app.momently

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.momently.resources.Res
import app.momently.resources.schibsted_bold
import app.momently.resources.schibsted_semibold
import org.jetbrains.compose.resources.Font

internal val Gutter = 20.dp
internal val Gap = 12.dp
// Keep keyboard feedback inside controls without drawing a ring over artwork or adjacent content.
internal val ColorScheme.focusFill: Color get() = surfaceContainerHigh
internal val PanelShape @Composable get() = MaterialTheme.shapes.large

// A style owns both palettes. Device brightness and a user's override are independent of the style.
internal class MomentlyStyle(
    val light: ColorScheme,
    val dark: ColorScheme,
    val shapes: Shapes,
    val typography: @Composable () -> Typography,
    val scene: ((ColorScheme) -> ThemeScene)? = null,
) {
    fun colors(mode: AppearanceMode, systemDark: Boolean) =
        if (mode == AppearanceMode.Dark || mode == AppearanceMode.System && systemDark) dark else light
}

internal val StitchStyle = MomentlyStyle(
    light = lightColorScheme(
        primary = Color(0xFF18181B), onPrimary = Color.White,
        primaryContainer = Color(0xFF27272A), onPrimaryContainer = Color.White,
        inversePrimary = Color(0xFFFAFAFA),
        secondary = Color(0xFFB45309), onSecondary = Color.White,
        secondaryContainer = Color(0xFFFEF3C7), onSecondaryContainer = Color(0xFF78350F),
        tertiary = Color(0xFF2563EB), onTertiary = Color.White,
        tertiaryContainer = Color(0xFFDBEAFE), onTertiaryContainer = Color(0xFF1E3A8A),
        background = Color(0xFFFAFAFA), onBackground = Color(0xFF18181B),
        surface = Color(0xFFFAFAFA), onSurface = Color(0xFF18181B),
        surfaceDim = Color(0xFFE4E4E7), surfaceBright = Color.White,
        surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF4F4F5),
        surfaceContainer = Color(0xFFEFEFF1), surfaceContainerHigh = Color(0xFFE4E4E7),
        surfaceContainerHighest = Color(0xFFD4D4D8), surfaceTint = Color(0xFF18181B),
        surfaceVariant = Color(0xFFE4E4E7), onSurfaceVariant = Color(0xFF52525B),
        inverseSurface = Color(0xFF18181B), inverseOnSurface = Color(0xFFFAFAFA),
        outline = Color(0xFF71717A), outlineVariant = Color(0xFFE4E4E7),
        error = Color(0xFFDC2626), onError = Color.White,
        errorContainer = Color(0xFFFEE2E2), onErrorContainer = Color(0xFF991B1B),
    ),
    dark = darkColorScheme(
        primary = Color(0xFFFAFAFA), onPrimary = Color(0xFF18181B),
        primaryContainer = Color(0xFF27272A), onPrimaryContainer = Color(0xFFFAFAFA),
        inversePrimary = Color(0xFF18181B),
        secondary = Color(0xFFFBBF24), onSecondary = Color(0xFF451A03),
        secondaryContainer = Color(0xFF78350F), onSecondaryContainer = Color(0xFFFEF3C7),
        tertiary = Color(0xFF60A5FA), onTertiary = Color(0xFF1B347D),
        tertiaryContainer = Color(0xFF1E3A8A), onTertiaryContainer = Color(0xFFDBEAFE),
        background = Color(0xFF09090B), onBackground = Color(0xFFFAFAFA),
        surface = Color(0xFF09090B), onSurface = Color(0xFFFAFAFA),
        surfaceDim = Color(0xFF09090B), surfaceBright = Color(0xFF27272A),
        surfaceContainerLowest = Color(0xFF09090B), surfaceContainerLow = Color(0xFF18181B),
        surfaceContainer = Color(0xFF1F1F23), surfaceContainerHigh = Color(0xFF27272A),
        surfaceContainerHighest = Color(0xFF3F3F46), surfaceTint = Color(0xFFFAFAFA),
        surfaceVariant = Color(0xFF27272A), onSurfaceVariant = Color(0xFFA1A1AA),
        inverseSurface = Color(0xFFFAFAFA), inverseOnSurface = Color(0xFF18181B),
        outline = Color(0xFF71717A), outlineVariant = Color(0xFF27272A),
        error = Color(0xFFFCA5A5), onError = Color(0xFF7F1D1D),
        errorContainer = Color(0xFF991B1B), onErrorContainer = Color(0xFFFEE2E2),
    ),
    shapes = Shapes(
        extraSmall = RoundedCornerShape(4.dp), small = RoundedCornerShape(8.dp),
        medium = RoundedCornerShape(10.dp), large = RoundedCornerShape(12.dp),
        extraLarge = RoundedCornerShape(16.dp),
    ),
    typography = { stitchTypography() },
)

@Composable
private fun stitchTypography(): Typography {
    val semi = Font(Res.font.schibsted_semibold, FontWeight.SemiBold)
    val bold = Font(Res.font.schibsted_bold, FontWeight.Bold)
    return remember(semi, bold) {
        val display = FontFamily(semi, bold)
        fun text(size: Int, line: Int, weight: Int, spacing: Float = 0f, family: FontFamily = FontFamily.SansSerif) =
            TextStyle(fontFamily = family, fontSize = size.sp, lineHeight = line.sp,
                fontWeight = FontWeight(weight), letterSpacing = spacing.sp)
        Typography(
            displayLarge = text(36, 44, 700, -.5f, display),
            displayMedium = text(32, 40, 700, -.4f, display),
            displaySmall = text(28, 34, 700, -.25f, display),
            headlineLarge = text(24, 32, 600, -.25f, display),
            headlineMedium = text(20, 28, 600, family = display),
            headlineSmall = text(18, 26, 600, family = display),
            titleLarge = text(18, 26, 600), titleMedium = text(16, 24, 600), titleSmall = text(14, 20, 600),
            bodyLarge = text(15, 24, 400), bodyMedium = text(14, 20, 400), bodySmall = text(13, 18, 400),
            labelLarge = text(14, 20, 500), labelMedium = text(12, 16, 500, .1f), labelSmall = text(12, 14, 500, .2f),
        )
    }
}

@Composable
internal fun MomentlyTheme(style: MomentlyStyle? = null, content: @Composable () -> Unit) {
    val appearance = LocalAppearance.current ?: rememberAppearance()
    val selected = style ?: when (appearance.palette) {
        ThemePalette.Stitch -> StitchStyle
        ThemePalette.Sakura -> SakuraStyle
    }
    val typography = selected.typography()
    val fonts = LocalFonts.current
    val family = fonts?.resolvedFamily()
    val percent = fonts?.percent ?: 100
    val customized = remember(typography, family, percent) { typography.adjustText(family, percent) }
    val colors = selected.colors(appearance.mode, isSystemInDarkTheme())
    val scale = rememberCoroutineScope().coroutineContext[MotionDurationScale]
    val reduced = LocalSystemReducedMotion.current == true || appearance.reducedMotion || scale?.scaleFactor == 0f
    val scene = remember(selected, colors) { selected.scene?.invoke(colors) }
    CompositionLocalProvider(
        LocalAppearance provides appearance, LocalReducedMotion provides reduced, LocalThemeScene provides scene,
    ) {
        ProvideAppLanguage(appearance.uiLanguage.overrideTag) {
            MaterialTheme(
                colorScheme = colors,
                motionScheme = if (reduced) StillMotion else MotionScheme.standard(),
                shapes = selected.shapes,
                typography = customized,
                content = content,
            )
        }
    }
}
