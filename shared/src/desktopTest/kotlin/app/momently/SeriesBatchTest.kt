package app.momently

import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.media.SeriesDraft
import app.momently.media.WatchDraft
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class SeriesBatchTest {
    @Test
    fun selectedSeasonOnlyAndExplicitConfirmationBeforeWriting() {
        val folder = Files.createTempDirectory("momently-season")
        val library = openMediaLibrary(folder.resolve("journal.db"))
        try {
            val shows = library.series
            val id = runBlocking {
                val id = shows.addSeries(SeriesDraft("High Road"))
                shows.recordEpisode(id, 1, 1, WatchDraft(null, "Keep"))
                shows.saveProgress(id, 1, 2, 17)
                shows.saveProgress(id, 1, 3, 0)
                shows.saveProgress(id, 0, 1, 6)
                id
            }
            runComposeUiTest {
                setContent { App(library, NoDocuments) }
                fun await(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                fun save() {
                    await("saveEntry").assertIsEnabled().performScrollTo().performClick()
                    waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("saveEntry").fetchSemanticsNodes().isEmpty() }
                }
                await("categorySeries").performClick()
                await("entry-$id").performClick()
                await("seriesBatch").performScrollTo().performClick()
                await("seriesBatch-1").assertIsNotEnabled()
                await("seriesBatch-2").assertIsOff()
                await("saveEntry").assertIsNotEnabled()
                await("seriesBatchAll").performScrollTo().performClick()
                await("seriesBatch-2").assertIsOn()
                await("seriesBatch-3").performScrollTo().performClick()
                await("seriesBatch-3").assertIsOff()
                // A concurrent import must not widen this explicit selection.
                runBlocking { shows.saveProgress(id, 1, 4, 0) }
                waitUntil(timeoutMillis = 10_000) {
                    onAllNodes(hasTestTag("saveEntry") and isNotEnabled()).fetchSemanticsNodes().isNotEmpty()
                }
                await("seriesBatch-2").assertIsOff()
                await("seriesBatch-3").assertIsOff()
                await("seriesBatch-2").performScrollTo().performClick()
                await("seriesThrough").performScrollTo().performTextReplacement("5")
                await("saveEntry").assertIsNotEnabled()
                await("seriesBatch-2").assertIsOff()
                await("seriesBatch-3").assertIsOff()
                await("seriesBatch-2").performScrollTo().performClick()
                assertEquals(1, runBlocking { shows.entries.first().single().watchedCount })
                save()
                waitUntil(timeoutMillis = 10_000) {
                    onAllNodesWithTag("clearEpisodeMark").fetchSemanticsNodes().size == 1
                }
                await("seriesNext").performScrollTo().performClick()
                await("seriesEpisode").assertTextContains("3")
                save()
                await("seriesBatch").performScrollTo().performClick()
                await("seriesUnmark").performScrollTo().performClick()
                await("saveEntry").assertIsNotEnabled()
                await("seriesBatch-2").assertIsOff().performScrollTo().performClick()
                await("seriesBatch-2").assertIsOn()
                save()
            }
            val show = runBlocking { shows.entries.first().single() }
            assertEquals(2, show.watchedCount)
            assertEquals(6, show.seasons.first().episodes.single().progressMinutes)
            assertEquals(4, show.seasons.last().episodes.size)
            assertFalse(show.seasons.last().episodes.last().watched)
            val (one, two, three) = show.seasons.last().episodes
            assertEquals("Keep", one.watches.single().note)
            assertFalse(two.watched)
            assertEquals(17, two.progressMinutes)
            assertTrue(three.watched)
            assertEquals(1, three.watches.size)
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }
}
