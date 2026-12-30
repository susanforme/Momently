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
import app.momently.media.MediaLibrary
import app.momently.media.SongDraft
import java.nio.file.Files
import kotlin.test.Test
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

@OptIn(ExperimentalTestApi::class)
class ShellNavigationTest {
    private fun withLibrary(block: (MediaLibrary) -> Unit) {
        val folder = Files.createTempDirectory("momently-navigation")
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
            onAllNodesWithTag(tag).fetchSemanticsNodes().size == 1
        }
        return onNodeWithTag(tag)
    }

    @Test
    fun compactActivityOpensTheLoggedSongAndExcludesStatusOnlyMarks() = withLibrary { library ->
        val listen = runBlocking {
            val movie = library.movies.addMovie("Status only", null, null, null)
            library.movies.setSeenWithoutHistory(movie, true)
            val song = library.music.addSong(SongDraft("Song with history", "Artist"))
            library.music.logListen(song, LocalDate(2024, 1, 15), "Quiet evening")
            library.music.addSong(SongDraft("Newer song", "Artist"))
            library.music.songs.first().single { it.id == song }.listens.single()
        }
        runComposeUiTest {
            setContent {
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.width(390.dp)) { App(library, NoDocuments) }
                }
            }
            await("libraryStats").performClick()
            await("overviewAll").performClick()
            waitUntil(timeoutMillis = 10_000) {
                onAllNodes(hasTestTag("overviewAll") and isSelected()).fetchSemanticsNodes().isNotEmpty()
            }
            await("overviewHero").performClick()
            val event = await("activity-song-${listen.id}")
            onNodeWithTag("logDay-2024-01-15").assertIsDisplayed()
            onNodeWithText("Status only").assertDoesNotExist()
            event.performClick()
            await("musicListen")
            onNodeWithText("Song with history").assertIsDisplayed()
            await("entryBack").performClick()
            await("activity-song-${listen.id}").assertIsDisplayed()
            await("shellBack").performClick()
            await("overviewAll").assertIsSelected()
            await("libraryModules").performClick()
            await("categoryMusic").performClick()
            await("musicSongs").performClick()
            await("entrySearch")
            await("musicSongs").assertIsSelected()
            onNodeWithText("Newer song").assertIsDisplayed()
        }
    }

    @Test
    fun searchFiltersAreReversibleAndBackReturnsToOverview() = withLibrary { library ->
        val game = runBlocking { library.games.saveGame(null, GameDraft("Ocean Road")) }
        val song = runBlocking { library.music.addSong(SongDraft("Ocean Air", "Pacific")) }
        runComposeUiTest {
            setContent { App(library, NoDocuments) }
            await("libraryStats").performClick()
            await("statsDashboard")
            await("librarySearch").performClick()
            await("libraryQuery").performTextInput("ocean")
            await("hit-$song")
            await("hit-$game")
            await("showSearchFilters").performClick()
            await("searchFilter-GAME").performClick().assertIsOn()
            onNodeWithTag("hit-$song").assertDoesNotExist()
            onNodeWithTag("hit-$game").assertIsDisplayed()
            await("searchFilter-GAME").performClick().assertIsOff()
            await("hit-$song").assertIsDisplayed()
            await("shellBack").performClick()
            await("libraryStats").assertIsSelected()
            await("overviewHero").assertIsDisplayed()
            onNodeWithTag("overviewBack").assertDoesNotExist()
            onNodeWithTag("libraryQuery").assertDoesNotExist()
        }
    }
}
