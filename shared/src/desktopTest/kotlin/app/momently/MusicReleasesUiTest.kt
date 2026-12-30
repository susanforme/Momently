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
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

@OptIn(ExperimentalTestApi::class)
class MusicReleasesUiTest {
    @Test
    fun compilationUsesItsOwnSequenceAndUnlinkRequiresConfirmation() {
        val dir = Files.createTempDirectory("momently-compilation")
        val library = openMediaLibrary(dir.resolve("library.db"))
        try {
            val (song, bonus) = runBlocking {
                val id = library.music.addSong(SongDraft("Shore", "River", "Flood", 2, disc = 1))
                library.music.logListen(id, LocalDate(2025, 1, 1), "Preserve")
                val bonus = library.music.addSong(SongDraft("Street", "Various", "Summer", 9, disc = 1))
                library.music.songs.first().single { it.id == id } to bonus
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
                fun click(tag: String) = await(tag).performScrollTo().performClick()
                await("categoryMusic").performClick()
                await("musicSongs").performClick()
                await("entry-" + song.id).performClick()
                click("musicReleaseAdd")
                input("releaseAlbum", "Flood")
                await("saveEntry").assertIsNotEnabled()
                input("releaseArtist", "Various")
                input("releaseAlbum", "Summer")
                input("releaseDisc", "0")
                await("saveEntry").assertIsNotEnabled()
                input("releaseDisc", "2")
                input("releaseTrack", "1")
                click("saveEntry")
                waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("saveEntry").fetchSemanticsNodes().isEmpty() }
                val songs = runBlocking { library.music.songs.first() }
                val album = songs.single { it.id == song.id }.releases.single().albumId
                assertEquals(listOf(bonus, song.id), songs.sortedWith(trackOrder { it.onAlbum(album) }).map { it.id })
                click("musicRelease-$album")
                await("track-$bonus").assertTextContains("09", substring = true)
                await("track-" + song.id).assertTextContains("01", substring = true)
                await("entryBack").performClick()
                await("musicAlbums").performClick()
                await("album-$album").performClick()
                await("directorySong-" + song.id).assertTextContains("River").performClick()
                await("musicRelease-$album").assertIsSelected()
                click("releaseUnlink-$album")
                await("releaseCancel").performClick()
                click("releaseUnlink-$album")
                await("releaseConfirm").performClick()
                waitUntil(timeoutMillis = 10_000) {
                    onAllNodesWithTag("musicRelease-$album").fetchSemanticsNodes().isEmpty()
                }
                await("musicRelease-" + song.albumId).assertIsSelected()
            }
            val now = runBlocking { library.music.songs.first() }
            assertEquals(2, now.size)
            assertEquals(song, now.single { it.id == song.id })
        } finally {
            library.close()
            dir.toFile().deleteRecursively()
        }
    }
}
