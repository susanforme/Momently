package app.momently

import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.media.SeriesDraft
import app.momently.media.WatchDraft
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

@OptIn(ExperimentalTestApi::class)
class SeriesCompactPageTest {
    @Test fun compactPageKeepsTheHeaderAndSeasonWhileReviewingHistoryAndNotes() {
        val folder = Files.createTempDirectory("series-compact")
        val db = openMediaLibrary(folder.resolve("library.db"))
        try {
            val id = runBlocking {
                val id = db.series.addSeries(SeriesDraft("Fogbound", note = "Night shots"))
                db.series.saveSeasonDetails(id, 1, 1)
                db.series.saveSeasonDetails(id, 2, 2)
                db.series.recordEpisode(id, 1, 1, WatchDraft(LocalDate(2024, 11, 2), "Opening"))
                db.series.saveEpisodeDetails(id, 2, 1, "The ship", null)
                id
            }
            runDesktopComposeUiTest(390, 800) {
                setContent { App(db, NoDocuments) }
                fun node(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                node("categorySeries").performClick()
                node("entry-$id").performClick()
                node("entryTitle").assertTextEquals("Fogbound")
                node("seriesTabEpisodes").assertIsSelected()
                node("seriesRecord-2-1").assertExists()
                node("season-1").performScrollTo().performClick()
                node("seriesRecord-1-1").assertExists()
                node("seriesTabHistory").performScrollTo().performClick()
                node("episodeWatchEdit").assertTextContains("Opening", substring = true)
                node("seriesTabProfile").performScrollTo().performClick()
                node("seriesPersonalNotes").performScrollTo().assertTextEquals("Night shots")
                node("artworkOpen").performScrollTo().assertIsDisplayed()
                node("entryBack").assertIsDisplayed()
                node("seriesNext").assertIsDisplayed()
                node("seriesTabEpisodes").performScrollTo().performClick()
                node("seriesRecord-1-1").assertExists()
                node("entryBack").performClick()
                node("entry-$id").assertIsDisplayed()
            }
            assertEquals(1, runBlocking { db.series.entries.first().single().watchedCount })
        } finally {
            db.close()
            folder.toFile().deleteRecursively()
        }
    }
}
