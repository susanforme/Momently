package app.momently

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.momently.data.openMediaLibrary
import app.momently.media.SongDraft
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class MusicAlbumShelfTest {
    private fun ComposeUiTest.await(tag: String): SemanticsNodeInteraction {
        waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
            onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
        return onNodeWithTag(tag)
    }

    @Test
    fun albumGridKeepsReleasesDistinctAndFacetsMustMatchTheSameTrack() {
        val dir = Files.createTempDirectory("momently-album-grid")
        val library = openMediaLibrary(dir.resolve("library.db"))
        try {
            val tracks = runBlocking {
                val music = library.music
                music.addSong(SongDraft("Single", "River"))
                music.addSong(SongDraft("Morning", "River", "Blue", 1, favorite = true))
                music.addSong(SongDraft("Rain", "River", "Blue", 2, rating = 0))
                music.addSong(SongDraft("Window", "Valley", "Blue", 1, rating = 17, favorite = true))
                music.songs.first().associateBy { it.details.title }
            }
            val morning = tracks.getValue("Morning")
            val rain = tracks.getValue("Rain")
            val river = "album-" + morning.albumId
            val valley = "album-" + tracks.getValue("Window").albumId
            runComposeUiTest {
                setContent { App(library, NoDocuments) }
                await("categoryMusic").performClick()
                await("musicAlbums").assertIsSelected()
                await(river).assertIsDisplayed()
                await(valley).assertIsDisplayed()
                onNodeWithText("Single").assertDoesNotExist()
                await("musicDirectorySearchSort").performClick()
                await("newAlbum").assertHasClickAction()
                await("musicDirectorySearchOrder2").performClick()
                onNodeWithTag("albumFilter3").assertDoesNotExist()
                await("musicDirectorySearchFilter").performClick()
                await("albumFilter3").performClick()
                await("albumFilter3").assertIsSelected()
                await(river).assertExists()
                await("musicDirectorySearchFilter").performClick()
                await("albumFilter2").performClick()
                onNodeWithTag(river).assertDoesNotExist()
                await(valley).assertExists()
                await("albumFilter2").performClick()
                await("musicDirectorySearch").performTextInput("Rain")
                await(river).assertIsDisplayed()
                onNodeWithTag(valley).assertDoesNotExist()
                await("entryList").performClick()
                await(river).performClick()
                await("albumLog").performClick()
                await("directorySong-" + rain.id).performClick()
                await("listenNote").performScrollTo().performTextInput("Once")
                await("saveEntry").performScrollTo().performClick()
                waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("saveEntry").fetchSemanticsNodes().isEmpty() }
                await("musicDirectoryBack").requestFocus().performKeyInput { pressKey(Key.Escape) }
                await("musicDirectorySearch").assertTextContains("Rain")
                await(river).assertIsFocused()
            }
            val saved = runBlocking { library.music.songs.first() }
            assertEquals(1, saved.sumOf { it.listens.size })
            assertEquals("Once", saved.single { it.id == rain.id }.listens.single().note)
            assertTrue(saved.single { it.id == morning.id }.listens.isEmpty())
        } finally {
            library.close()
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun compactAlbumCreationRequiresOneRealTrackAndDoesNotInventAListen() {
        val dir = Files.createTempDirectory("momently-add-album")
        val library = openMediaLibrary(dir.resolve("library.db"))
        try {
            runComposeUiTest {
                setContent { Box(Modifier.width(360.dp)) { App(library, NoDocuments) } }
                await("categoryMusic").performClick()
                await("addEntry").performClick()
                await("addManual").performClick()
                await("musicAlbum").performScrollTo().performTextInput("Tides")
                await("musicArtist").performScrollTo().performTextInput("River")
                await("saveEntry").assertIsNotEnabled()
                await("musicTitle").performScrollTo().performTextInput("Shore")
                await("saveEntry").assertIsEnabled().performScrollTo().performClick()
                await("musicTotals").assertIsDisplayed()
                await("albumLog").performClick()
                await("listenDay")
                await("cancelEntry").performScrollTo().performClick()
                await("albumAddTrack").performScrollTo().performClick()
                await("addManual").performClick()
                await("musicAlbum").assertTextContains("Tides")
                await("musicArtist").assertTextContains("River")
                await("musicTitle").performScrollTo().performTextInput("Night")
                await("saveEntry").performScrollTo().performClick()
                waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("saveEntry").fetchSemanticsNodes().isEmpty() }
                await("musicDirectoryBack").performClick()
                await("musicAlbums").assertIsSelected()
                await("albumFilter1").performClick()
                onNodeWithTag("albumCollection").assertDoesNotExist()
                await("albumFilter1").performClick()
                await("albumCollection").assertExists()
            }
            val saved = runBlocking { library.music.songs.first() }
            assertEquals(setOf("Shore", "Night"), saved.map { it.details.title }.toSet())
            assertEquals(1, saved.map { it.albumId }.distinct().size)
            assertTrue(saved.all { it.details.album == "Tides" && it.albumId != null && it.listens.isEmpty() })
        } finally {
            library.close()
            dir.toFile().deleteRecursively()
        }
    }
}
