package app.momently

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.momently.media.inspectArtwork
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.*
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class StitchThemeTest {
    private class MemoryStore(var text: String? = null) : AppearanceStore {
        override fun read(key: String) = text
        override fun write(key: String, value: String) { text = value }
    }

    @Test
    fun appearanceFollowsTheDeviceUntilOverriddenAndSurvivesReopening() {
        val store = MemoryStore("unknown")
        val state = AppearanceState(store)
        assertSame(StitchStyle.light, StitchStyle.colors(state.mode, false))
        assertSame(StitchStyle.dark, StitchStyle.colors(state.mode, true))
        state.select(AppearanceMode.Dark)
        assertSame(StitchStyle.dark, StitchStyle.colors(AppearanceState(store).mode, false))
        state.select(AppearanceMode.Light)
        assertSame(StitchStyle.light, StitchStyle.colors(AppearanceState(store).mode, true))
        state.select(AppearanceMode.System)
        assertEquals(AppearanceMode.System, AppearanceState(store).mode)
    }

    @Test
    fun reducedMotionIsIndependentFromThemeAndKeepsBusyFeedback() = runComposeUiTest {
        val system = mutableStateOf(false)
        val values = mutableMapOf<String, String>()
        val store = object : AppearanceStore {
            override fun read(key: String) = values[key]
            override fun write(key: String, value: String) { values[key] = value }
        }
        val state = AppearanceState(store)
        state.select(AppearanceMode.Dark)
        setContent {
            CompositionLocalProvider(LocalAppearance provides state, LocalSystemReducedMotion provides system.value) {
                MomentlyTheme {
                    androidx.compose.foundation.layout.Column {
                        if (LocalReducedMotion.current) BusyBar(Modifier.testTag("staticFeedback"))
                        Box(Modifier.width(320.dp)) { AppearanceScreen({}, {}, {}) }
                    }
                }
            }
        }
        onNodeWithTag("reduceMotion").performScrollTo().assertIsDisplayed().assertIsOff().performClick().assertIsOn()
        onNodeWithTag("staticFeedback").assertIsDisplayed()
        assertTrue(AppearanceState(store).reducedMotion)
        assertEquals(AppearanceMode.Dark, AppearanceState(store).mode)
        onNodeWithTag("reduceMotion").performScrollTo().assertIsDisplayed().performClick().assertIsOff()
        onNodeWithTag("staticFeedback").assertDoesNotExist()
        runOnIdle { system.value = true }
        onNodeWithTag("motionSystem").performScrollTo().assertIsDisplayed()
        onNodeWithTag("staticFeedback").assertIsDisplayed()
        onNodeWithTag("reduceMotion").assertIsOff()
        assertFalse(AppearanceState(store).reducedMotion)
        runOnIdle { system.value = false }
        onNodeWithTag("motionSystem").assertDoesNotExist()
    }

    @Test
    fun textRolesHaveReadableContrastInBothModes() {
        for (c in listOf(StitchStyle.light, StitchStyle.dark)) {
            for ((fg, bg) in listOf(c.onPrimary to c.primary, c.onSurface to c.surface,
                c.onSurfaceVariant to c.surfaceContainerLow, c.secondary to c.surfaceContainerLowest,
                c.tertiary to c.surfaceContainerLowest, c.onSecondaryContainer to c.secondaryContainer)) {
                val a = fg.luminance()
                val b = bg.luminance()
                assertTrue((maxOf(a,b) + .05f) / (minOf(a,b) + .05f) >= 4.5f, "Contrast of $fg on $bg")
            }
        }
    }

    @Test
    fun compactAppearanceRemainsUsableIfThePreferenceCannotBeWritten() = runComposeUiTest {
        val state = AppearanceState(object : AppearanceStore {
            override fun read(key: String): String? = error("unavailable")
            override fun write(key: String, value: String) = error("unavailable")
        })
        setContent {
            CompositionLocalProvider(LocalAppearance provides state, LocalShellCompact provides true) {
                MomentlyTheme {
                    Box(Modifier.width(320.dp)) { AppearanceScreen({}, {}, {}) }
                }
            }
        }
        onNodeWithTag("appearance-system").assertIsSelected()
        onNodeWithTag("appearance-dark").performScrollTo().performClick().assertIsSelected()
        assertTrue(state.temporary)
        onNodeWithTag("appearance-light").performScrollTo().performClick().assertIsSelected()
        onNodeWithTag("appearance-system").performScrollTo().performClick().assertIsSelected()
        onNodeWithTag("appearanceServers").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun largeLocalCoverIsDownscaledAndEvictedCoverHasNoBitmap() = runBlocking {
        val output = ByteArrayOutputStream()
        ImageIO.write(BufferedImage(800, 1200, BufferedImage.TYPE_INT_RGB), "png", output)
        val art = inspectArtwork(output.toByteArray())
        val thumbnail = assertNotNull(art.thumbnail())
        assertEquals(320 to 480, thumbnail.width to thumbnail.height)
        assertNull(art.copy(bytes = null).thumbnail())
    }
}
