package app.momently

import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class ArtworkSettingsTest {
    @Test
    fun clearingRequiresConfirmationAndKeepsOriginals() {
        val folder = Files.createTempDirectory("momently-artwork-settings")
        val library = openMediaLibrary(folder.resolve("library.db"))
        try {
            val store = library.enrichment
            runBlocking {
                val movie = MediaRef(MediaKind.MOVIE, library.movies.addMovie("Movie", null, null, null))
                val song = MediaRef(MediaKind.MUSIC, library.music.addSong(SongDraft("Song", "Artist")))
                store.setArtwork(movie, Artwork(ArtworkSource.URL, "https://example.org/image.jpg", 1, 1, ByteArray(27)))
                store.setArtwork(song, Artwork(ArtworkSource.FILE, null, 1, 1, ByteArray(33)))
            }
            runComposeUiTest {
                setContent { MomentlyTheme { ArtworkSettings(store) } }
                val clear = onNodeWithTag("settingsClearCache")
                waitUntil(timeoutMillis = 10_000) {
                    onAllNodes(hasTestTag("settingsClearCache") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
                }
                clear.performClick()
                onNodeWithTag("settingsClearCancel").performClick()
                assertEquals(ArtworkUsage(33, 27, 0), runBlocking { store.artworkUsage() })
                clear.performClick()
                onNodeWithTag("settingsClearConfirm").performClick()
                waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("0 B").fetchSemanticsNodes().size == 2 }
                clear.assertIsNotEnabled()
                assertEquals(ArtworkUsage(33, 0, 0), runBlocking { store.artworkUsage() })
            }
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }
}
