package app.momently

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.momently.data.openMediaLibrary
import app.momently.media.SongDraft
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class MusicDetailsUiTest {
    @Test
    fun guestIsDiscoverableAndDiscsSortBeforeTrackNumbers() {
        val folder = Files.createTempDirectory("momently-disc")
        val library = openMediaLibrary(folder.resolve("library.db"))
        try {
            val first = runBlocking {
                library.music.addSong(SongDraft("One", "River", "Tides", 9, disc = 1))
            }
            runComposeUiTest {
                setContent { Box(Modifier.width(390.dp)) { App(library, NoDocuments) } }
                fun await(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                fun input(tag: String, value: String) = await(tag).performScrollTo().performTextReplacement(value)
                await("categoryMusic").performClick()
                await("musicSongs").performClick()
                await("addEntry").performClick()
                await("addManual").performClick()
                input("musicTitle", "Two")
                input("musicArtist", "River")
                input("musicGuests", "River")
                await("saveEntry").assertIsNotEnabled()
                input("musicGuests", "B, B\nAda")
                input("musicGenre", "Pop")
                input("musicDisc", "2")
                await("saveEntry").assertIsNotEnabled()
                input("musicAlbum", "Tides")
                input("musicTrack", "1")
                await("saveEntry").performScrollTo().assertIsEnabled().performClick()
                await("musicGuestNames").assertTextContains("B, B · Ada")
                await("musicGenreValue").assertTextContains("Pop", substring = true)
                val tracks = runBlocking { library.music.songs.first() }.sortedWith(albumTrackOrder)
                assertEquals(listOf(first, tracks.last().id), tracks.map { it.id })
                val second = tracks.last()
                assertEquals(listOf("B, B", "Ada"), second.details.collaborators)
                await("entryBack").performClick()
                await("musicArtists").performClick()
                await("artist-" + second.collaboratorIds.last()).performClick()
                await("directorySong-" + second.id).assertExists()
                onNodeWithTag("directorySong-$first").assertDoesNotExist()
            }
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }
}
