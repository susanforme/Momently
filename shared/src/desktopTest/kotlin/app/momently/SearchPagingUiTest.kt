package app.momently

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.Test
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class SearchPagingUiTest {
    @Test
    fun retryKeepsResultsAndNewFiltersAndTextResetTheVisiblePrefix() {
        val folder = Files.createTempDirectory("momently-search-pages")
        val library = openMediaLibrary(folder.resolve("library.db"))
        try {
            val song = runBlocking {
                repeat(52) { library.games.saveGame(null, GameDraft("Ocean " + it.toString().padStart(2, '0'))) }
                library.music.addSong(SongDraft("Ocean Waves", "Sky"))
            }
            val flaky = object : MediaLibrary by library {
                var failFirst = true
                var failMore = true
                override fun searchAfter(term: String, filter: SearchFilter, limit: Int, after: MediaHit?): Flow<SearchPage> {
                    if (failMore) {
                        failMore = false
                        return flow { error("Simulated cursor failure") }
                    }
                    return library.searchAfter(term, filter, limit, after)
                }
                override fun searchPage(term: String, filter: SearchFilter, limit: Int): Flow<SearchPage> {
                    if (failFirst) {
                        failFirst = false
                        return flow { error("Simulated read failure") }
                    }
                    return library.searchPage(term, filter, limit)
                }
            }
            runComposeUiTest {
                setContent { Box(Modifier.width(390.dp)) { App(flaky, NoDocuments) } }
                fun await(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                fun count(expected: Int) {
                    waitUntil(conditionDescription = "$expected matches", timeoutMillis = 10_000) {
                        onAllNodes(hasTestTag("searchCount") and hasText(expected.toString(), substring = true))
                            .fetchSemanticsNodes().isNotEmpty()
                    }
                }
                await("librarySearch").performClick()
                await("libraryQuery").performTextInput("ocean")
                await("searchRetry").performClick()
                count(50)
                await("searchResults").performScrollToNode(hasTestTag("searchLoadMore"))
                await("searchLoadMore").performClick()
                await("searchRetry").assertIsDisplayed()
                count(50)
                await("searchRetry").performClick()
                count(53)
                await("searchResults").performScrollToNode(hasTestTag("hit-$song"))
                await("hit-$song").assertIsDisplayed()
                await("showSearchFilters").performClick()
                await("searchFilter-GAME").performScrollTo().performClick()
                count(50)
                onNodeWithText("Ocean 00").assertIsDisplayed()
                await("resetSearchFilters").performClick()
                count(50)
                await("libraryQuery").performTextReplacement("Waves")
                await("hit-$song").assertIsDisplayed()
                count(1)
            }
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }
}
