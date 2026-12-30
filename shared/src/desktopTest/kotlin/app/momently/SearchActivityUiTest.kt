package app.momently

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.momently.data.openMediaLibrary
import app.momently.media.WatchDraft
import java.nio.file.Files
import kotlin.test.Test
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

@OptIn(ExperimentalTestApi::class)
class SearchActivityUiTest {
    @Test
    fun invalidRangeBlocksApplyThenStatusAndActivityMatchTheSameMovie() {
        val folder = Files.createTempDirectory("momently-status-search")
        val library = openMediaLibrary(folder.resolve("library.db"))
        try {
            val (match, wrongDay, otherKind) = runBlocking {
                val watched = WatchDraft(LocalDate(2024, 2, 29))
                val first = library.movies.addMovie("Dawn", null, null, watched)
                val old = library.movies.addMovie("Moon", null, null, WatchDraft(LocalDate(2022, 1, 1)))
                val show = library.series.addSeries(app.momently.media.SeriesDraft("Sunset"))
                library.series.recordEpisode(show, 1, 1, watched)
                Triple(first, old, show)
            }
            runComposeUiTest {
                setContent { Box(Modifier.width(390.dp)) { App(library, NoDocuments) } }
                fun await(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                fun option(tag: String): SemanticsNodeInteraction {
                    await("searchFilterOptions").performScrollToNode(hasTestTag(tag))
                    return await(tag).performScrollTo()
                }
                await("librarySearch").performClick()
                await("searchAdvanced").performClick()
                option("searchActivityFrom").performTextReplacement("2024-02-30")
                await("applySearchFilters").assertIsNotEnabled()
                option("searchActivityFrom").performTextReplacement("2024-02-29")
                option("searchActivityTo").performTextReplacement("2024-02-28")
                await("applySearchFilters").assertIsNotEnabled()
                option("searchActivityTo").performTextReplacement("2024-02-29")
                option("searchStatus-MOVIE_WATCHED").performClick()
                onNodeWithTag("searchStatus-MOVIE_PROGRESS").assertDoesNotExist()
                await("applySearchFilters").assertIsEnabled().performClick()
                await("hit-$match").assertIsDisplayed()
                onNodeWithTag("hit-$wrongDay").assertDoesNotExist()
                onNodeWithTag("hit-$otherKind").assertDoesNotExist()
                await("resetSearchFilters").performClick()
                onNodeWithTag("hit-$match").assertDoesNotExist()
            }
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }
}
