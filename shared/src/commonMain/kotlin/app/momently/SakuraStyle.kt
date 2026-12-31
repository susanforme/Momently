package app.momently

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp

// Stitch Sakura keeps the same geometry and type ramp in both brightness modes.
internal val SakuraStyle = MomentlyStyle(
    scene = { colors ->
        ThemeScene(
            backdrop = { SakuraBackdrop(it) },
            readingTint = colors.background.copy(alpha = .48f),
            rail = colors.surfaceContainerLow.copy(alpha = .8f),
            selected = colors.surfaceContainer,
            accent = colors.primary,
            toolbar = colors.background.copy(alpha = .75f),
            compactToolbar = colors.background.copy(alpha = .85f),
            controlFill = colors.surfaceContainerLowest.copy(alpha = .90f),
            posterRows = StretchPosterRows,
            artworkShade = Color(0xFF9C3E54),
            artworkStar = Color(0xFFFDBFC8),
        )
    },
    light = lightColorScheme(
        primary = Color(0xFF9C3E54), onPrimary = Color.White,
        primaryContainer = Color(0xFFE87A90), onPrimaryContainer = Color(0xFF64132B),
        inversePrimary = Color(0xFFFFB2BE),
        secondary = Color(0xFF815159), onSecondary = Color.White,
        secondaryContainer = Color(0xFFFDBFC8), onSecondaryContainer = Color(0xFF794B53),
        tertiary = Color(0xFF006D38), onTertiary = Color.White,
        tertiaryContainer = Color(0xFF4FAE6F), onTertiaryContainer = Color(0xFF003C1C),
        background = Color(0xFFFFF8F7), onBackground = Color(0xFF22191A),
        surface = Color(0xFFFFF8F7), onSurface = Color(0xFF22191A),
        surfaceDim = Color(0xFFE7D6D7), surfaceBright = Color(0xFFFFF8F7),
        surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFFFF0F1),
        surfaceContainer = Color(0xFFFCEAEB), surfaceContainerHigh = Color(0xFFF6E4E5),
        surfaceContainerHighest = Color(0xFFF0DEE0), surfaceTint = Color(0xFF9C3E54),
        surfaceVariant = Color(0xFFF7DCDF), onSurfaceVariant = Color(0xFF554245),
        inverseSurface = Color(0xFF382E2F), inverseOnSurface = Color(0xFFFFECEE),
        outline = Color(0xFF836E70), outlineVariant = Color(0xFFDAC0C3),
        error = Color(0xFFBA1A1A), onError = Color.White,
        errorContainer = Color(0xFFFFDAD6), onErrorContainer = Color(0xFF93000A),
        scrim = Color.Black,
    ),
    dark = darkColorScheme(
        primary = Color(0xFFFFB2BE), onPrimary = Color(0xFF600F28),
        primaryContainer = Color(0xFFE87A90), onPrimaryContainer = Color(0xFF64132B),
        inversePrimary = Color(0xFF9C3E54),
        secondary = Color(0xFFF4B7C0), onSecondary = Color(0xFF4C242C),
        secondaryContainer = Color(0xFF663A42), onSecondaryContainer = Color(0xFFE1A6AF),
        tertiary = Color(0xFF7BDA97), onTertiary = Color(0xFF00391A),
        tertiaryContainer = Color(0xFF4FAE6F), onTertiaryContainer = Color(0xFF003C1C),
        background = Color(0xFF1A1112), onBackground = Color(0xFFF0DEE0),
        surface = Color(0xFF1A1112), onSurface = Color(0xFFF0DEE0),
        surfaceDim = Color(0xFF1A1112), surfaceBright = Color(0xFF413638),
        surfaceContainerLowest = Color(0xFF140C0D), surfaceContainerLow = Color(0xFF22191A),
        surfaceContainer = Color(0xFF271D1E), surfaceContainerHigh = Color(0xFF312729),
        surfaceContainerHighest = Color(0xFF3D3233), surfaceTint = Color(0xFFFFB2BE),
        surfaceVariant = Color(0xFF554245), onSurfaceVariant = Color(0xFFDAC0C3),
        inverseSurface = Color(0xFFF0DEE0), inverseOnSurface = Color(0xFF382E2F),
        // Lift #A28B8E by two levels per channel for 3.02:1 against surfaceVariant.
        outline = Color(0xFFA48D90), outlineVariant = Color(0xFF554245),
        error = Color(0xFFFFB4AB), onError = Color(0xFF690005),
        errorContainer = Color(0xFF93000A), onErrorContainer = Color(0xFFFFDAD6),
        scrim = Color.Black,
    ),
    shapes = StitchStyle.shapes,
    typography = StitchStyle.typography,
)

// CSS grid distributes spare height across the rows when all posters fit.
private object StretchPosterRows : Arrangement.Vertical {
    override val spacing = 24.dp

    override fun Density.arrange(totalSize: Int, sizes: IntArray, outPositions: IntArray) {
        if (sizes.isEmpty()) return
        val gap = spacing.roundToPx()
        val extra = (totalSize - sizes.sum() - gap * (sizes.size - 1)).coerceAtLeast(0)
        var y = 0
        for (i in sizes.indices) {
            outPositions[i] = y + extra * i / sizes.size
            y += sizes[i] + gap
        }
    }
}
