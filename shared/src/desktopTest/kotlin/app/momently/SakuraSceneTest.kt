package app.momently

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.momently.data.openMediaLibrary
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class SakuraSceneTest {
    @Test fun compactPagesShareTheScene() = checkPages(390, 844)
    @Test fun desktopPagesShareTheScene() = checkPages(1280, 900)

    private fun checkPages(width: Int, height: Int) {
        val dir = Files.createTempDirectory("momently-scenes")
        val library = openMediaLibrary(dir.resolve("library.db"))
        val state = AppearanceState(object : AppearanceStore {
            override fun read(key: String): String? = null
            override fun write(key: String, value: String) = Unit
        }).apply {
            select(AppearanceMode.Light)
            selectPalette(ThemePalette.Sakura)
        }
        try {
            runDesktopComposeUiTest(width, height) {
                setContent {
                    CompositionLocalProvider(LocalAppearance provides state, LocalSystemReducedMotion provides true) {
                        App(library, NoDocuments)
                    }
                }
                fun await(tag: String) {
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                }
                // Sample the canopy, away from the rail, toolbar and bottom tabs.
                fun pinkPixels(): Int {
                    val pixels = onRoot().captureToImage().toPixelMap()
                    var count = 0
                    for (y in height / 2 until height * 4 / 5 step 2) {
                        for (x in width * 2 / 3 until width step 2) {
                            val color = pixels[x, y]
                            if (color.red > .8f && color.red - color.green > .075f) count++
                        }
                    }
                    return count
                }
                await("addMovie")
                assertTrue(pinkPixels() > 100)
                for (tab in listOf("categoryGames", "categorySeries", "categoryMusic")) {
                    onNodeWithTag(tab).performClick()
                    await("addEntry")
                    assertTrue(pinkPixels() > 100, tab)
                }
                onNodeWithTag("librarySettings").performClick()
                await("appearance")
                assertTrue(pinkPixels() > 10)
                runOnIdle { state.selectPalette(ThemePalette.Stitch) }
                onNodeWithTag("appearance").assertExists()
                assertEquals(0, pinkPixels())
            }
        } finally {
            library.close()
            dir.toFile().deleteRecursively()
        }
    }
}
