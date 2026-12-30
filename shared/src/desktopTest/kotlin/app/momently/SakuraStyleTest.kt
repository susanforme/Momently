package app.momently

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SakuraStyleTest {
    @Test
    fun sakuraUsesStitchLayoutAndResolvesBrightnessIndependently() {
        assertSame(StitchStyle.shapes, SakuraStyle.shapes)
        assertSame(StitchStyle.typography, SakuraStyle.typography)
        assertSame(SakuraStyle.light, SakuraStyle.colors(AppearanceMode.Light, true))
        assertSame(SakuraStyle.dark, SakuraStyle.colors(AppearanceMode.Dark, false))
        assertEquals(Color(0xFF9C3E54), SakuraStyle.colors(AppearanceMode.System, false).primary)
        assertEquals(Color(0xFFFFB2BE), SakuraStyle.colors(AppearanceMode.System, true).primary)
        assertEquals(Color(0xFFFFF8F7), SakuraStyle.light.surface)
        assertEquals(Color(0xFF1A1112), SakuraStyle.dark.surface)
        for (palette in listOf(SakuraStyle.light, SakuraStyle.dark)) {
            assertEquals(Color(0xFFE87A90), palette.primaryContainer)
            assertEquals(Color(0xFF4FAE6F), palette.tertiaryContainer)
            assertEquals(palette.primary, palette.surfaceTint)
        }
    }

    @Test
    fun bothPalettesMeetTextAndControlContrastThresholds() {
        fun checkContrast(foreground: Color, background: Color, minimum: Float = 4.5f) {
            val a = foreground.luminance()
            val b = background.luminance()
            val ratio = (maxOf(a, b) + .05f) / (minOf(a, b) + .05f)
            assertTrue(ratio >= minimum, "$foreground on $background has contrast $ratio, expected at least $minimum")
        }
        for (c in listOf(SakuraStyle.light, SakuraStyle.dark)) {
            checkContrast(c.onPrimary, c.primary)
            checkContrast(c.onPrimaryContainer, c.primaryContainer)
            checkContrast(c.onSecondary, c.secondary)
            checkContrast(c.onSecondaryContainer, c.secondaryContainer)
            checkContrast(c.onTertiary, c.tertiary)
            checkContrast(c.onTertiaryContainer, c.tertiaryContainer)
            checkContrast(c.onError, c.error)
            checkContrast(c.onErrorContainer, c.errorContainer)
            checkContrast(c.onBackground, c.background)
            checkContrast(c.inverseOnSurface, c.inverseSurface)
            checkContrast(c.inversePrimary, c.inverseSurface)
            for (surface in listOf(c.surface, c.surfaceDim, c.surfaceBright, c.surfaceVariant,
                c.surfaceContainerLowest, c.surfaceContainerLow, c.surfaceContainer,
                c.surfaceContainerHigh, c.surfaceContainerHighest)) {
                for (ink in listOf(c.onSurface, c.onSurfaceVariant, c.primary, c.secondary, c.tertiary, c.error)) {
                    checkContrast(ink, surface)
                }
                checkContrast(c.outline, surface, 3f)
            }
        }
    }
}
