package app.momently

import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.media.SeriesDraft
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class EpisodeInfoFlowTest {
    @Test
    fun enterSeasonAndEditEpisodeWithoutLoggingAViewing() {
        val folder = Files.createTempDirectory("momently-episode-form")
        val library = openMediaLibrary(folder.resolve("shows.db"))
        try {
            val id = runBlocking { library.series.addSeries(SeriesDraft("Orchard")) }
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
                await("seasonDetails").performScrollTo().performClick()
                await("seasonExpected").performTextInput("0")
                await("saveEntry").assertIsNotEnabled()
                await("seasonExpected").performTextReplacement("6")
                save()
                await("seasonSummary").assertTextContains("6", substring = true)
                await("episodeNew").performScrollTo().performClick()
                await("episodeTitle").performTextInput("First bloom")
                await("episodeAiredOn").performTextInput("2025-02-29")
                await("saveEntry").assertIsNotEnabled()
                await("episodeAiredOn").performTextReplacement("2024-02-29")
                save()
                await("episodeDetails-1-1").performScrollTo().performClick()
                await("episodeTitle").assertTextContains("First bloom").performTextReplacement("Spring")
                await("episodeAiredOn").assertTextContains("2024-02-29").performTextClearance()
                save()
            }
            val show = runBlocking { library.series.entries.first().single() }
            assertEquals(0, show.watchedCount)
            assertEquals(6L, show.expectedCount)
            val episode = show.seasons.single().episodes.single()
            assertEquals("Spring", episode.title)
            assertNull(episode.airedOn)
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }
}
