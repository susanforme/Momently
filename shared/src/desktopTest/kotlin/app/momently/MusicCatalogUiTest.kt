package app.momently

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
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

@OptIn(ExperimentalTestApi::class)
class MusicCatalogUiTest {
    private fun ComposeUiTest.await(tag: String): SemanticsNodeInteraction {
        waitUntil(conditionDescription = tag, timeoutMillis = 10000) {
            onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
        return onNodeWithTag(tag)
    }

    @Test
    fun compactStandaloneAlbumListenAndRestoreWithoutTracks() {
        val dir = Files.createTempDirectory("album-profile")
        val library = openMediaLibrary(dir.resolve("library.db"))
        try {
            runComposeUiTest {
                setContent { Box(Modifier.width(390.dp)) { App(library, NoDocuments) } }
                fun input(tag: String, value: String) = await(tag).performScrollTo().performTextInput(value)
                fun click(tag: String) = await(tag).apply { if (!isDisplayed()) performScrollTo() }.performClick()
                fun save() {
                    click("saveEntry")
                    waitUntil(timeoutMillis = 10000) { onAllNodesWithTag("saveEntry").fetchSemanticsNodes().isEmpty() }
                }
                click("categoryMusic")
                click("musicArtists")
                click("newArtist")
                input("artistName", "River")
                input("artistAliases", "Flow")
                save()
                val person = runBlocking { library.music.artists.first().single() }
                await("artist-" + person.id)
                click("musicAlbums")
                click("musicDirectorySearchSort")
                click("newAlbum")
                input("catalogAlbumName", "Tides")
                input("catalogEdition", "CD")
                input("catalogArtistQuery", "Flow")
                click("chooseArtist-" + person.id)
                input("catalogAlbumReview", "First pressing")
                save()
                val album = runBlocking { library.music.albums.first().single() }
                assertEquals("CD", album.edition)
                assertTrue(album.listens.isEmpty())
                click("logAlbum")
                input("albumListenNote", "Front to back")
                save()
                click("albumProfileTab")
                await("albumHistory")
                click("removeAlbum")
                save()
                click("musicDirectorySearchSort")
                click("albumTrash")
                click("restoreAlbum-" + album.id)
                save()
                await("album-" + album.id)
            }
            runBlocking {
                val album = library.music.albums.first().single()
                assertFalse(album.trashed)
                assertEquals("First pressing", album.review)
                assertEquals("Front to back", album.listens.single().note)
                assertTrue(library.music.songs.first().isEmpty())
            }
        } finally {
            library.close()
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun opensAlbumByIdentityAndAttachesToCorrectArtistAndEdition() {
        val dir = Files.createTempDirectory("album-target")
        val library = openMediaLibrary(dir.resolve("library.db"))
        try {
            val album = runBlocking {
                val music = library.music
                val first = music.saveArtist(null, ArtistDraft("A", listOf("Alpha")))
                val second = music.saveArtist(null, ArtistDraft("A", listOf("Another")))
                music.saveAlbum(null, AlbumDraft("Rain", first, "CD"))
                music.saveAlbum(null, AlbumDraft("Rain", second, "CD"))
                music.saveAlbum(null, AlbumDraft("Rain", second, "LP"))
            }
            runComposeUiTest {
                var target by mutableStateOf<OpenEntry?>(null)
                target = OpenEntry("album:$album") { target = null }
                setContent { WithMetadata(library.enrichment, NoDocuments) { MusicShelf(library.music, target) } }
                await("albumBoard").assertIsDisplayed()
                await("albumTracksTab").assertIsSelected()
                await("albumCreditsTab").performClick()
                await("albumCredits").assertIsDisplayed()
                await("albumTracksTab").performClick()
                await("albumAddTrack").performScrollTo().performClick()
                await("addManual").performClick()
                await("musicTitle").performScrollTo().performTextInput("Track")
                await("saveEntry").performScrollTo().performClick()
                waitUntil(timeoutMillis = 10000) { onAllNodesWithTag("saveEntry").fetchSemanticsNodes().isEmpty() }
                assertNull(target)
                assertEquals(album, runBlocking { library.music.songs.first().single().albumId })
            }
        } finally {
            library.close()
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun sameNamePrimaryArtistDoesNotInheritAnotherArtistsReissue() {
        val dir = Files.createTempDirectory("artist-target")
        val library = openMediaLibrary(dir.resolve("library.db"))
        try {
            val (person, own, reissue) = runBlocking {
                val music = library.music
                val first = music.saveArtist(null, ArtistDraft("Echo"))
                val other = music.saveArtist(null, ArtistDraft("Echo"))
                val album = music.saveAlbum(null, AlbumDraft("Rain", first, "CD"))
                val different = music.saveAlbum(null, AlbumDraft("Rain", other, "LP"))
                val song = music.saveRecording(null, SongDraft("Track", "Echo", "Rain"), RecordingSelection(first, album))
                music.attachRelease(song, "Echo", "Rain", null, null, RecordingSelection(other, different))
                Triple(first, album, different)
            }
            runComposeUiTest {
                val target = OpenEntry("artist:$person") {}
                setContent { WithMetadata(library.enrichment, NoDocuments) { MusicShelf(library.music, target) } }
                await("album-$own").assertExists()
                onNodeWithTag("album-$reissue").assertDoesNotExist()
            }
        } finally {
            library.close()
            dir.toFile().deleteRecursively()
        }
    }
}
