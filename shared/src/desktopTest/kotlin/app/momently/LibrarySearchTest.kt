package app.momently

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.momently.data.openMediaLibrary
import app.momently.media.GameDraft
import app.momently.media.MediaKind
import app.momently.media.MediaRef
import app.momently.media.SongDraft
import java.nio.file.Files
import kotlin.test.Test
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class LibrarySearchTest {
    @Test
    fun filtersWorkWithoutTextAndResetKeepsTheKeyword() {
        val folder = Files.createTempDirectory("momently-filters")
        val library = openMediaLibrary(folder.resolve("journal.db"))
        try {
            val (first, second) = runBlocking {
                val film = library.movies.addMovie("Ocean film", 2014, 17, null)
                val another = library.movies.addMovie("Ocean waves", 2015, 12, null)
                val selected = setOf(MediaRef(MediaKind.MOVIE, film))
                library.management.setFavorite(selected, true)
                library.management.addTag(selected, "Coast")
                film to another
            }
            runComposeUiTest {
                setContent { App(library, NoDocuments) }
                fun await(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                await("librarySearch").performClick()
                await("searchAdvanced").performClick()
                await("searchOnlyFavorites").performClick()
                await("searchMinRating").performTextInput("8.5")
                await("searchMaxRating").performTextInput("7")
                await("applySearchFilters").assertIsNotEnabled()
                await("searchMaxRating").performTextClearance()
                await("searchMinYear").performTextInput("2014")
                await("searchFilterOptions").performScrollToNode(hasTestTag("searchTag-Coast"))
                await("searchTag-Coast").performClick()
                await("applySearchFilters").assertIsEnabled().performClick()
                await("hit-$first").assertIsDisplayed()
                onNodeWithTag("hit-$second").assertDoesNotExist()
                await("libraryQuery").performTextInput("ocean")
                await("hit-$first").assertIsDisplayed()
                await("resetSearchFilters").performClick()
                await("hit-$second").assertIsDisplayed()
                await("libraryQuery").assertTextContains("ocean")
            }
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun compactSearchOpensTheSelectedSongAndReturnsToItsCollection() {
        val folder = Files.createTempDirectory("momently-search")
        try {
            val library = openMediaLibrary(folder.resolve("journal.db"))
            try {
                val gameId = runBlocking { library.games.saveGame(null, GameDraft("Ocean Road")) }
                val songId = runBlocking { library.music.addSong(SongDraft("Ocean Air", "Pacific")) }
                // Insert another song last so opening the newest entry would fail this test.
                val otherId = runBlocking { library.music.addSong(SongDraft("Sunrise", "Hills")) }

                runComposeUiTest {
                    setContent {
                        Box(Modifier.fillMaxSize()) {
                            Box(Modifier.width(390.dp)) { App(library, NoDocuments) }
                        }
                    }

                    fun awaitTag(tag: String) {
                        waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                            onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                        }
                    }

                    awaitTag("librarySearch")
                    onNodeWithTag("librarySearch").performClick()
                    awaitTag("libraryQuery")
                    onNodeWithTag("libraryQuery").performTextInput("ocean")
                    awaitTag("hit-$gameId")
                    awaitTag("hit-$songId")
                    onNodeWithTag("hit-$otherId").assertDoesNotExist()
                    onNodeWithTag("hit-$songId").performClick()

                    awaitTag("musicListen")
                    onNodeWithText("Ocean Air").assertIsDisplayed()
                    onNodeWithTag("entrySearch").assertDoesNotExist()
                    onNodeWithTag("entryBack").performClick()

                    awaitTag("categoryMovies")
                    onNodeWithTag("categoryMovies").assertIsSelected()
                    onNodeWithTag("musicListen").assertDoesNotExist()
                    onNodeWithTag("librarySearch").performClick()
                    awaitTag("hit-$songId")
                    onNodeWithTag("libraryQuery").assertTextContains("ocean")
                }
            } finally {
                library.close()
            }
        } finally {
            folder.toFile().deleteRecursively()
        }
    }
}
