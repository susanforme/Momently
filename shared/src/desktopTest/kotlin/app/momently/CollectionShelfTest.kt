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
import app.momently.media.GameStatus
import app.momently.media.SongDraft
import java.nio.file.Files
import kotlin.test.Test
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class CollectionShelfTest {
    @Test
    fun compactCollectionRetainsSearchFilterAndLayoutAndOpensOnlyMatchingAlbumTracks() {
        val dir = Files.createTempDirectory("momently-collection")
        val library = openMediaLibrary(dir.resolve("library.db"))
        try {
            val (first, second, unrelated) = runBlocking {
                library.games.saveGame(null, GameDraft("East", "PC"))
                library.games.saveGame(null, GameDraft("West", "PC", status = GameStatus.PLAYING))
                val other = library.music.addSong(SongDraft("Different", "Another artist", "Blue", 1))
                val one = library.music.addSong(SongDraft("First", "Same artist", "Blue", 1))
                val two = library.music.addSong(SongDraft("Second", "Same artist", "Blue", 2))
                Triple(one, two, other)
            }
            runComposeUiTest {
                setContent {
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.width(390.dp)) { App(library, NoDocuments) }
                    }
                }
                fun node(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                node("categoryGames").performClick()
                node("entryList").performClick()
                onNodeWithTag("entrySearch").assertDoesNotExist()
                onNodeWithTag("libraryManage").assertDoesNotExist()
                node("gameShelfActions").performClick()
                node("libraryManage").assertIsDisplayed()
                node("gameShelfFind").performClick()
                node("entrySearch").performTextInput("pc")
                node("entrySearchFilter").performClick()
                node("entryFilter1").performClick()
                onNodeWithText("East").assertDoesNotExist()
                onNodeWithText("West").performClick()
                node("entryBack").performClick()
                node("entrySearch").assertTextContains("pc")
                node("entryGrid").assertExists()
                node("entryFilter1").assertIsSelected()
                node("categoryMusic").performClick()
                node("musicSongs").performClick()
                node("entry-$second").performClick()
                node("track-$first").performScrollTo().performClick()
                node("track-$first").assertIsSelected()
                onNodeWithTag("track-$unrelated").assertDoesNotExist()
                node("entryBack").performClick()
                node("entryList").assertExists()
            }
        } finally {
            library.close()
            dir.toFile().deleteRecursively()
        }
    }
}
