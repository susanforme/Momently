package app.momently

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class PaletteSettingsTest {
    private class Memory : AppearanceStore {
        val values = mutableMapOf<String, String>()
        var writable = true
        override fun read(key: String) = values[key]
        override fun write(key: String, value: String) {
            check(writable)
            values[key] = value
        }
    }

    @Test
    fun switchingPalettesPreservesDarkModeAcrossRestarts() = runComposeUiTest {
        val store = Memory()
        val state = AppearanceState(store)
        setContent {
            CompositionLocalProvider(LocalAppearance provides state, LocalShellCompact provides true) {
                MomentlyTheme { Box(Modifier.width(320.dp)) { AppearanceScreen({}, {}, {}) } }
            }
        }
        onNodeWithTag("paletteStitch").assertIsSelected()
        onNodeWithTag("appearance-dark").performScrollTo().performClick()
        onNodeWithTag("paletteSakura").performScrollTo().performClick().assertIsSelected()
        onNodeWithTag("appearance-dark").assertIsSelected()
        runOnIdle {
            val restored = AppearanceState(store)
            assertEquals(ThemePalette.Sakura, restored.palette)
            assertEquals(AppearanceMode.Dark, restored.mode)
        }
        onNodeWithTag("paletteStitch").performScrollTo().performClick().assertIsSelected()
        runOnIdle { assertEquals(ThemePalette.Stitch, AppearanceState(store).palette) }
    }

    @Test
    fun unsupportedPaletteFallsBackAndAnUnsuccessfulWriteCanBeRetried() {
        val store = Memory()
        store.values["appearance.palette"] = "unknown"
        val state = AppearanceState(store)
        assertEquals(ThemePalette.Stitch, state.palette)
        store.writable = false
        state.selectPalette(ThemePalette.Sakura)
        assertTrue(state.paletteTemporary)
        assertEquals(ThemePalette.Sakura, state.palette)
        assertEquals(ThemePalette.Stitch, AppearanceState(store).palette)
        store.writable = true
        state.selectPalette(ThemePalette.Sakura)
        assertFalse(state.paletteTemporary)
        assertEquals(ThemePalette.Sakura, AppearanceState(store).palette)
    }
}
