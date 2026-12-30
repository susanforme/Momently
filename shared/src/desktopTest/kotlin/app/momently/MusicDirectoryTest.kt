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
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

@OptIn(ExperimentalTestApi::class)
class MusicDirectoryTest {
    @Test
    fun artistAndAlbumBrowsersKeepDistinctIdsTrackOrderAndPlayCounts() {
        val folder = Files.createTempDirectory("momently-discography")
        val library = openMediaLibrary(folder.resolve("library.db"))
        try {
            val songs = runBlocking {
                val music = library.music
                val day = LocalDate(2025, 1, 20)
                val a = music.addSong(SongDraft("Sunrise", "Port", "Blue", 1))
                music.addSong(SongDraft("Evening", "Port", "Blue", 2))
                music.addSong(SongDraft("Bonus", "Port", "Blue"))
                music.addSong(SongDraft("Single", "Port"))
                music.addSong(SongDraft("Different", "Lakes", "Blue", 1))
                music.logListen(a, day, "First")
                music.logListen(a, day, "Again")
                music.songs.first().associateBy { it.details.title }
            }
            val first = songs.getValue("Sunrise")
            val second = songs.getValue("Evening")
            val bonus = songs.getValue("Bonus")
            val other = songs.getValue("Different")
            assertNotNull(first.albumId)
            assertEquals(first.artistId, second.artistId)
            assertNotEquals(first.albumId, other.albumId)
            assertEquals(listOf(first, second, bonus), listOf(bonus, second, first).sortedWith(albumTrackOrder))
            runComposeUiTest {
                setContent { Box(Modifier.width(390.dp)) { App(library, NoDocuments) } }
                fun await(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                await("categoryMusic").performClick()
                await("musicArtists").performClick()
                await("artist-" + first.artistId).performClick()
                await("musicTotals").assertTextContains("4", substring = true)
                onNodeWithTag("album-" + other.albumId).assertDoesNotExist()
                await("album-" + first.albumId).performClick()
                await("musicTotals").assertTextContains("3", substring = true).assertTextContains("2", substring = true)
                onNodeWithTag("directorySong-" + other.id).assertDoesNotExist()
                await("directorySong-" + second.id).performScrollTo().performClick()
                await("musicListen").assertExists()
                await("track-" + second.id).assertIsSelected()
                await("musicDirectoryBack").performClick()
                await("directorySong-" + first.id).assertExists()
                await("musicDirectoryBack").performClick()
                await("album-" + first.albumId).assertExists()
                await("musicDirectoryBack").performClick()
                await("musicAlbums").performClick()
                await("musicDirectorySearch").performTextInput("Lakes")
                await("album-" + other.albumId).performClick()
                await("directorySong-" + other.id).assertExists()
                onNodeWithTag("directorySong-" + first.id).assertDoesNotExist()
            }
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }
}
