package app.momently

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class RecordingReleaseUiTest {
    @Test
    fun positionsOnlyFillAnEmptyDraftAndAnUnlinkedRecordingPreventsSaving() {
        val dir = Files.createTempDirectory("release-selection")
        val library = openMediaLibrary(dir.resolve("library.db"))
        try {
            val id = "1593ac88-15c8-4358-b269-582c6455b504"
            val candidate = MetadataCandidate(ProviderId.MUSICBRAINZ, id, "Test", "", "und",
                "https://musicbrainz.org/recording/$id")
            val draft = SongDraft("Recording", "Singer", "Original", 2)
            val song = runBlocking {
                library.music.addSong(draft, candidate)
                library.music.songs.first().single()
            }
            val ref = MediaRef(MediaKind.MUSIC, song.id)
            var calls = 0
            val service = object : MetadataService {
                override suspend fun search(provider: ProviderId, kind: MediaKind, query: String, language: String) =
                    error("Unexpected search")
                override suspend fun download(source: ArtworkSource, url: String) = error("Unexpected artwork")
                override suspend fun releases(recording: String, offset: Int): ReleasePage {
                    assertEquals(id, recording)
                    if (++calls == 1) throw ProviderBusyException()
                    if (offset == 0) return ReleasePage(emptyList(), 25)
                    assertEquals(25, offset)
                    return ReleasePage(listOf(RecordingRelease("edition", "Summer", "Various", "2000 · US")), null)
                }
                override suspend fun positions(recording: String, release: String): List<TrackLocation> {
                    assertEquals(id, recording)
                    assertEquals("edition", release)
                    return listOf(TrackLocation(1, 5), TrackLocation(2, 7))
                }
            }
            val sources = EntrySources(library.enrichment, service, NoDocuments)
            runComposeUiTest {
                setContent {
                    CompositionLocalProvider(LocalSources provides sources) {
                        MomentlyTheme { androidx.compose.foundation.layout.Column { MusicReleases(library.music, song, null) {} } }
                    }
                }
                fun await(tag: String, enabled: Boolean = true): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodes(hasTestTag(tag) and (if (enabled) isEnabled() else isNotEnabled()))
                            .fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                fun click(tag: String) = await(tag).performScrollTo().performClick()
                await("musicReleaseAdd").performClick()
                await("releaseAlbum")
                await("browseReleases")
                assertEquals(0, calls)
                await("releaseAlbum").performTextReplacement("My draft")
                onNodeWithTag("browseReleases").assertDoesNotExist()
                await("releaseAlbum").performTextClearance()
                click("browseReleases")
                click("releaseRetry")
                click("releaseNext")
                click("releaseChoice-edition")
                click("releaseChange")
                click("releaseChoice-edition")
                click("trackChoice-2-7")
                await("releaseAlbum").assertTextContains("Summer")
                await("releaseTrack").assertTextContains("7")
                await("saveEntry")
                assertTrue(runBlocking { library.music.songs.first().single().releases.isEmpty() })
                runBlocking { library.enrichment.unlink(ref, ProviderId.MUSICBRAINZ) }
                await("saveEntry", false)
                runBlocking { library.enrichment.link(ref, candidate) }
                click("saveEntry")
                waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("saveEntry").fetchSemanticsNodes().isEmpty() }
            }
            val stored = runBlocking { library.music.songs.first().single() }
            assertEquals(song, stored.copy(releases = emptyList()))
            with(stored.releases.single()) {
                assertEquals("Summer", album)
                assertEquals("Various", artist)
                assertEquals(2, disc)
                assertEquals(7, track)
            }
        } finally {
            library.close()
            dir.toFile().deleteRecursively()
        }
    }
}
