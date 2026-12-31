package app.momently

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class MusicArtistBoardTest {
    @Test fun compactArtistEditionSelection() = verify(390)
    @Test fun desktopArtistEditionSelection() = verify(1120)

    @Test fun desktopAlbumCanAddAnEditionWithoutCopyingPersonalData() {
        val dir = Files.createTempDirectory("album-edition")
        val library = openMediaLibrary(dir.resolve("library.db"))
        try {
            val artist = runBlocking { library.music.saveArtist(null, ArtistDraft("River")) }
            val album = runBlocking { library.music.saveAlbum(null, AlbumDraft("Tides", artist, "CD", 17, true, "Memo")) }
            runDesktopComposeUiTest(1120, 844) {
                val target = OpenEntry("album:$album") {}
                setContent {
                    CompositionLocalProvider(LocalShellCompact provides false) {
                        WithMetadata(library.enrichment, NoDocuments) { MusicShelf(library.music, target) }
                    }
                }
                fun node(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                node("albumAddVersion").performScrollTo().performClick()
                node("albumVersionName").performTextInput("cd")
                node("saveEntry").assertIsNotEnabled()
                node("albumVersionName").performTextReplacement("LP")
                node("saveEntry").assertIsEnabled().performClick()
                waitUntil(timeoutMillis = 10000) { onAllNodesWithTag("saveEntry").fetchSemanticsNodes().isEmpty() }
                val editions = runBlocking { library.music.albums.first() }
                assertEquals("Memo", editions.single { it.id == album }.review)
                val lp = editions.single { it.edition == "LP" }
                assertEquals(artist, lp.artistId)
                assertEquals("Tides", lp.title)
                assertEquals("", lp.review)
                assertFalse(lp.favorite)
                assertNull(lp.rating)
                node("albumEdition-" + lp.id).assertIsSelected()
            }
        } finally {
            library.close()
            dir.toFile().deleteRecursively()
        }
    }

    private fun verify(width: Int) {
        val dir = Files.createTempDirectory("artist-board")
        val library = openMediaLibrary(dir.resolve("library.db"))
        try {
            val artist = runBlocking {
                val id = library.music.saveArtist(null, ArtistDraft("River", listOf("Stream")))
                library.music.saveAlbum(null, AlbumDraft("Tides", id, "CD"))
                library.music.saveAlbum(null, AlbumDraft("Tides", id, "LP"))
                id
            }
            val albums = runBlocking { library.music.albums.first() }
            val (first, other) = albums.sortedBy { it.id }
            runDesktopComposeUiTest(width, 844) {
                val target = OpenEntry("artist:$artist") {}
                setContent {
                    CompositionLocalProvider(LocalShellCompact provides (width < 840)) {
                        WithMetadata(library.enrichment, NoDocuments) { MusicShelf(library.music, target) }
                    }
                }
                fun node(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                node("artistBoard").assertIsDisplayed()
                node("editionMenu-" + first.id).performClick()
                node("pickEdition-" + other.id).performClick()
                node("listenAlbum-" + other.id).performClick()
                node("albumListenNote").performTextInput("An entire album")
                node("saveEntry").performScrollTo().performClick()
                waitUntil(timeoutMillis = 10000) { onAllNodesWithTag("saveEntry").fetchSemanticsNodes().isEmpty() }
                waitUntil(conditionDescription = "Album count changes without track plays", timeoutMillis = 10000) {
                    val label = onNodeWithTag("musicTotals").fetchSemanticsNode().config[SemanticsProperties.Text].single().text
                    Regex("[0-9]+").findAll(label).map { it.value }.toList() == listOf("0", "0", "1")
                }
                node("correctArtist").performClick()
                node("fixArtist-" + other.id).performClick()
                node("switchArtist").assertExists()
            }
            runBlocking {
                val saved = library.music.albums.first()
                assertTrue(saved.single { it.id == first.id }.listens.isEmpty())
                assertEquals("An entire album", saved.single { it.id == other.id }.listens.single().note)
                assertTrue(library.music.songs.first().isEmpty())
            }
        } finally {
            library.close()
            dir.toFile().deleteRecursively()
        }
    }
}
