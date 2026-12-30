package app.momently

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class MusicNavigationTest {
    private fun ComposeUiTest.await(tag: String): SemanticsNodeInteraction {
        waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
            onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
        return onNodeWithTag(tag)
    }

    @Test
    fun trackJumpsKeepCompilationAndBackReturnsToTheOriginalDirectoryRow() {
        val dir = Files.createTempDirectory("momently-track-jumps")
        val library = openMediaLibrary(dir.resolve("library.db"))
        try {
            val songs = runBlocking {
                val music = library.music
                val a = music.addSong(SongDraft("Sunrise", "Ray", "Dawn", 3))
                val b = music.addSong(SongDraft("Rain", "River", "Flood", 6))
                music.addRelease(a, "Various", "Weather", 1, 1)
                music.addRelease(b, "Various", "Weather", 1, 2)
                music.songs.first().associateBy { it.details.title }
            }
            val a = songs.getValue("Sunrise")
            val b = songs.getValue("Rain")
            val compilation = a.releases.single().albumId
            runComposeUiTest {
                setContent { App(library, NoDocuments) }
                fun jumpToRain() {
                    await("musicRelease-$compilation").performScrollTo().performClick()
                    await("track-" + b.id).performScrollTo().performClick()
                    await("musicRelease-" + b.albumId)
                    await("musicRelease-$compilation").assertIsSelected()
                    await("track-" + b.id).assertIsSelected()
                    await("track-" + a.id).assertIsNotSelected()
                }
                await("categoryMusic").performClick()
                await("musicSongs").performClick()
                await("entry-" + a.id).performClick()
                jumpToRain()
                await("entryBack").performClick()
                await("entry-" + b.id).performClick()
                await("musicRelease-" + b.albumId).assertIsSelected()
                await("entryBack").performClick()

                await("musicArtists").performClick()
                await("artist-" + a.artistId).performClick()
                await("album-" + a.albumId).performClick()
                await("directorySong-" + a.id).performClick()
                jumpToRain()
                fun backTo(tag: String) {
                    await("musicDirectoryBack").requestFocus().performKeyInput { pressKey(Key.Escape) }
                    await(tag).assertIsFocused()
                }
                backTo("directorySong-" + a.id)
                backTo("album-" + a.albumId)
                backTo("artist-" + a.artistId)
            }
        } finally {
            library.close()
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun failedNextPageCanReturnToPreviousResultsWithoutRepeatingTheRequest() {
        val calls = mutableListOf<Int>()
        val service = object : MetadataService {
            override suspend fun search(provider: ProviderId, kind: MediaKind, query: String, language: String) =
                error("Unexpected search")
            override suspend fun download(source: ArtworkSource, url: String) = error("Unexpected artwork")
            override suspend fun releases(recording: String, offset: Int): ReleasePage {
                calls += offset
                if (offset > 0) throw ProviderBusyException()
                return ReleasePage(listOf(RecordingRelease("album", "Summer", "River", "2000")), 25)
            }
        }
        runComposeUiTest {
            setContent {
                MomentlyTheme {
                    Column { RecordingReleasePicker(service, "recording") { _, _ -> error("Unexpected selection") } }
                }
            }
            await("browseReleases").performClick()
            await("releaseNext").performClick()
            await("releaseRetry")
            await("releasePrevious").performClick()
            await("releaseChoice-album").assertIsDisplayed()
            onNodeWithTag("releaseRetry").assertDoesNotExist()
            runOnIdle { assertEquals(listOf(0, 25), calls) }
        }
    }
}
