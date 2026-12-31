package app.momently

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.media.SongDraft
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class SakuraSceneTest {
    private fun preferences() = AppearanceState(object : AppearanceStore {
        override fun read(key: String): String? = null
        override fun write(key: String, value: String) = Unit
    })

    @Test fun compactPagesShareTheScene() = checkPages(390, 844)
    @Test fun desktopPagesShareTheScene() = checkPages(1280, 900)

    @Test fun desktopPaperBlendsIntoPage() = checkPaper(1280, 949, 644, 750)
    @Test fun compactPaperBlendsIntoPage() = checkPaper(390, 844, 110, 655)

    private fun checkPaper(width: Int, height: Int, treeLeft: Int, y: Int) = runDesktopComposeUiTest(width, height) {
        val state = preferences().apply { select(AppearanceMode.Light) }
        setContent {
            CompositionLocalProvider(LocalAppearance provides state, LocalSystemReducedMotion provides true) {
                MomentlyTheme(SakuraStyle) { PageSurface(Modifier.fillMaxSize()) {} }
            }
        }
        for (mode in listOf(AppearanceMode.Light, AppearanceMode.Dark)) {
            runOnIdle { state.select(mode) }
            val pixels = onRoot().captureToImage().toPixelMap()
            val background = SakuraStyle.colors(mode, false).background.toArgb()
            // Cross the left edge in an unpainted patch below the canopy.
            for (row in y until y + 10) {
                for (x in treeLeft - 4 until treeLeft + 16) {
                    assertEquals(background, pixels[x, row].toArgb(), "$mode at ($x, $row)")
                }
            }
        }
    }

    @Test fun motionStopsWithoutRemovingTheScene() = runDesktopComposeUiTest(390, 844) {
        mainClock.autoAdvance = false
        val reduced = mutableStateOf(false)
        val state = preferences()
        setContent {
            CompositionLocalProvider(LocalAppearance provides state, LocalSystemReducedMotion provides reduced.value) {
                MomentlyTheme(SakuraStyle) { PageSurface(Modifier.fillMaxSize()) {} }
            }
        }
        fun frame(): IntArray {
            mainClock.advanceTimeBy(200)
            val image = onRoot().captureToImage()
            return IntArray(image.width * image.height).also { image.readPixels(it) }
        }
        val first = frame()
        assertFalse(first.contentEquals(frame()))
        reduced.value = true
        val still = frame()
        assertTrue(still.contentEquals(frame()))
        assertTrue(still.toSet().size > 100)
    }

    private fun checkPages(width: Int, height: Int) {
        val dir = Files.createTempDirectory("momently-scenes")
        val library = openMediaLibrary(dir.resolve("library.db"))
        val state = preferences().apply {
            select(AppearanceMode.Light)
            selectPalette(ThemePalette.Sakura)
        }
        try {
            val song = runBlocking { library.music.addSong(SongDraft("Spring", "Orchard")) }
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
                onNodeWithTag("musicSongs").performClick()
                await("entry-$song")
                onNodeWithTag("entry-$song").performClick()
                await("entryBack")
                if (width < 768) assertTrue(pinkPixels() > 100, "compact song details")
                onNodeWithTag("entryBack").performClick()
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
