package app.momently

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.momently.data.openMediaLibrary
import app.momently.media.MediaLibrary
import app.momently.media.WatchDraft
import java.nio.file.Files
import kotlin.test.Test
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

@OptIn(ExperimentalTestApi::class)
class SearchMemoryTest {
    private fun withLibrary(block: (MediaLibrary) -> Unit) {
        val folder = Files.createTempDirectory("momently-browse")
        try {
            val library = openMediaLibrary(folder.resolve("library.db"))
            try {
                block(library)
            } finally {
                library.close()
            }
        } finally {
            folder.toFile().deleteRecursively()
        }
    }

    private fun ComposeUiTest.await(tag: String): SemanticsNodeInteraction {
        waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
            onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
        return onNodeWithTag(tag)
    }

    @Test
    fun resultAndTabSwitchPreserveTheCurrentSearchUntilClearedOrLibraryChanges() = withLibrary { library ->
        val (favorite, other) = runBlocking {
            val id = library.movies.addMovie("Ocean crossing", null, null, null)
            library.movies.setFavorite(id, true)
            id to library.movies.addMovie("Ocean waves", null, null, null)
        }
        val current = mutableStateOf(library)
        runComposeUiTest {
            setContent { App(current.value, NoDocuments) }
            await("librarySearch").performClick()
            await("libraryQuery").performTextInput("ocean")
            await("showSearchFilters").performClick()
            await("searchFilter-MOVIE").performClick()
            await("searchAdvanced").performClick()
            await("searchOnlyFavorites").performClick()
            await("applySearchFilters").performClick()
            await("hit-$favorite").performClick()
            await("movieBack").performClick()

            await("librarySearch").performClick()
            await("libraryQuery").assertIsFocused().assertTextContains("ocean")
            await("searchFilter-MOVIE").assertIsOn()
            await("hit-$favorite").assertIsDisplayed()
            onNodeWithTag("hit-$other").assertDoesNotExist()
            await("resetSearchFilters").performClick()
            await("hit-$other").assertIsDisplayed()
            onNodeWithTag("libraryQuery").assertTextContains("ocean")

            await("showSearchFilters").performClick()
            await("searchFilter-MOVIE").performClick()
            await("clearQuery").performClick()
            await("shellBack").performClick()
            await("librarySettings").performClick()
            await("librarySearch").performClick()
            onNodeWithTag("clearQuery").assertDoesNotExist()
            await("searchFilter-MOVIE").assertIsOn()
            await("libraryQuery").assertIsFocused().performTextInput("private")
            // A new session must not inherit the previous library's terms or filters.
            runOnIdle { current.value = object : MediaLibrary by library {} }
            await("librarySearch").performClick()
            await("searchFilter-MOVIE").assertIsOff()
            onNodeWithTag("clearQuery").assertDoesNotExist()
            onNodeWithTag("resetSearchFilters").assertDoesNotExist()
        }
    }

    @Test
    fun compactDrillRetainsItsPeriodAcrossPreviewAndSearchWhileOverviewKeepsItsOwnRange() = withLibrary { library ->
        val event = runBlocking {
            val movie = library.movies.addMovie("Morning", 2019, null, WatchDraft(LocalDate(2025, 1, 4)))
            library.movies.addWatch(movie, WatchDraft(LocalDate(2025, 2, 4)))
            library.movies.entries.first().single().watches.single { it.date == LocalDate(2025, 1, 4) }.id
        }
        runComposeUiTest {
            setContent { Box(Modifier.width(390.dp)) { App(library, NoDocuments) } }
            await("libraryStats").performClick()
            await("overviewAll").performClick()
            waitUntil(timeoutMillis = 10_000) {
                onAllNodes(hasTestTag("overviewAll") and isSelected()).fetchSemanticsNodes().isNotEmpty()
            }
            await("overviewHero").performClick()
            await("logStats").performClick()
            await("statsYear").performClick()
            await("statsYear-2025").performClick()
            await("statsMonth").performClick()
            await("statsMonth-1").performClick()
            await("activity-film-$event").performClick()
            await("movieBack").performClick()
            await("libraryStats").assertIsSelected()
            await("statsMonth").assertExists()
            await("activity-film-$event").assertIsDisplayed()
            onNodeWithTag("logDay-2025-02-04").assertDoesNotExist()

            await("librarySearch").performClick()
            await("shellBack").performClick()
            await("statsMonth").performClick()
            await("statsMonth-all").performClick()
            await("logDay-2025-02-04").assertExists()
            await("shellBack").performClick()
            await("overviewAll").assertIsSelected()
            await("librarySettings").performClick()
            await("libraryStats").performClick()
            await("overviewAll").assertIsSelected()
            onNodeWithTag("statsMonth").assertDoesNotExist()
        }
    }
}
