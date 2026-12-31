package app.momently

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class MetadataPanelTest {
    @Test
    fun savesOnlyConfirmedLocalOriginalsAndRejectsChangesDuringReview() {
        val folder = Files.createTempDirectory("momently-export-file")
        val library = openMediaLibrary(folder.resolve("library.db"))
        try {
            val service = FixtureService()
            val store = library.enrichment
            val original = runBlocking { service.download(ArtworkSource.FILE, "fixture") }.copy(url = null)
            val bytes = checkNotNull(original.bytes)
            assertEquals("png", originalExtension(bytes))
            val ref = runBlocking {
                val id = library.music.addSong(SongDraft("Song", "Singer"))
                val key = MediaRef(MediaKind.MUSIC, id)
                store.setArtwork(key, original, ArtworkRole.ARTIST)
                store.setArtwork(key, original.copy(source = ArtworkSource.URL, url = "https://example.org/public.png"))
                key
            }
            val writes = mutableListOf<ByteArray>()
            runComposeUiTest {
                setContent {
                    MomentlyTheme {
                        MetadataPanel(ref, "Song", store, service, saveImage = {
                            writes.add(it)
                            writes.size > 1
                        }) { null }
                    }
                }
                fun await(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                fun click(tag: String) = await(tag).performScrollTo().performClick()
                await("artworkOpen").performClick()
                await("artworkRetry")
                onNodeWithTag("artworkSaveOriginal").assertDoesNotExist()
                click("artRole-ARTIST")
                click("artworkSaveOriginal")
                await("metadataQuestion").assertTextContains("Song", substring = true)
                await("metadataCancel").performClick()
                assertTrue(writes.isEmpty())
                repeat(2) {
                    click("artworkSaveOriginal")
                    await("metadataConfirm").performClick()
                    waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("metadataConfirm").fetchSemanticsNodes().isEmpty() }
                    assertEquals(it + 1, writes.size)
                    assertTrue(bytes.contentEquals(writes.last()))
                    if (it == 0) onNodeWithTag("metadataNotice").assertDoesNotExist()
                }
                await("metadataNotice")
                click("artworkSaveOriginal")
                runBlocking { store.removeArtwork(ref, ArtworkRole.ARTIST) }
                await("metadataConfirm").performClick()
                await("metadataNotice")
                assertEquals(2, writes.size)
                await("metadataCancel").performClick()
                onNodeWithTag("artworkSaveOriginal").assertDoesNotExist()
            }
            assertEquals(1, service.downloads)
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }

    private class FixtureService : MetadataService {
        var searches = 0
        var downloads = 0
        val result = MetadataCandidate(
            ProviderId.TVMAZE, "123", "A Show", "Series description", "und",
            "https://www.tvmaze.com/shows/123", "https://static.tvmaze.com/uploads/images/medium_portrait/1/123.png",
        )

        override suspend fun search(provider: ProviderId, kind: MediaKind, query: String, language: String): List<MetadataCandidate> {
            assertEquals(ProviderId.TVMAZE, provider)
            assertEquals(MediaKind.SERIES, kind)
            assertEquals("Private title", query)
            searches++
            return listOf(result)
        }

        override suspend fun download(source: ArtworkSource, url: String): Artwork {
            downloads++
            val bytes = ByteArrayOutputStream()
            ImageIO.write(BufferedImage(12, 18, BufferedImage.TYPE_INT_RGB), "png", bytes)
            return Artwork(source, url, 12, 18, bytes.toByteArray())
        }
    }

    @Test
    fun restoredIdentityWithoutSnapshotIsVisibleAndUnlinksOnlyAfterConfirmation() {
        val folder = Files.createTempDirectory("metadata-identity")
        val source = openMediaLibrary(folder.resolve("source.db"))
        val target = openMediaLibrary(folder.resolve("target.db"))
        try {
            val service = FixtureService()
            val ref = runBlocking {
                val page = MetadataCandidate(ProviderId.TMDB, "783", "Film", "", "en-US",
                    "https://www.themoviedb.org/movie/783", screen = ScreenInfo(complete = true))
                val id = source.movies.addMovie("Private", 2010, null, null, page)
                target.backup.restore(source.backup.exportJson(includeArtwork = false))
                MediaRef(MediaKind.MOVIE, id)
            }
            val store = target.enrichment
            assertTrue(runBlocking { store.links(ref).first().isEmpty() })
            assertEquals("783", runBlocking { store.identities(ref).first()[ProviderId.TMDB] })
            runComposeUiTest {
                setContent {
                    MomentlyTheme { Column { MetadataPanel(ref, "Private", store, service) { null } } }
                }
                fun await(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                await("metadataOpen").performClick()
                await("metadataQuery")
                onNodeWithTag("metadataIdOnly-TMDB").assertExists()
                await("metadataUnlink-783").performScrollTo().performClick()
                await("metadataCancel").performClick()
                assertEquals("783", runBlocking { store.identities(ref).first()[ProviderId.TMDB] })
                await("metadataUnlink-783").performScrollTo().performClick()
                await("metadataConfirm").performClick()
                waitUntil(timeoutMillis = 10_000) {
                    onAllNodesWithTag("metadataIdOnly-TMDB").fetchSemanticsNodes().isEmpty()
                }
                assertTrue(runBlocking { store.identities(ref).first().isEmpty() })
                assertEquals(ref.id, runBlocking { target.movies.entries.first().single().id })
                assertEquals(0, service.searches)
            }
        } finally {
            source.close()
            target.close()
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun linkingAStorePageDoesNotSendTheLocalGameTitle() {
        val folder = Files.createTempDirectory("metadata-page")
        val library = openMediaLibrary(folder.resolve("library.db"))
        try {
            val service = FixtureService()
            val ref = MediaRef(MediaKind.GAME, runBlocking { library.games.saveGame(null, GameDraft("Private")) })
            runComposeUiTest {
                setContent { MomentlyTheme { MetadataPanel(ref, "Private", library.enrichment, service) { null } } }
                fun await(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                await("metadataOpen").performClick()
                await("metadataProvider-STEAM").performScrollTo().performClick()
                await("gamePageReference").performTextReplacement("783?invalid")
                onNodeWithTag("metadataLink-783").assertDoesNotExist()
                await("gamePageReference").performTextReplacement("783")
                await("metadataLink-783").performScrollTo().performClick()
                await("metadataUnlink-783")
                assertEquals(0, service.searches)
                assertEquals(0, service.downloads)
            }
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun searchAndCoverRequireSeparateOptInsAndCacheClearPreservesTheLink() {
        val folder = Files.createTempDirectory("momently-metadata")
        try {
            val library = openMediaLibrary(folder.resolve("library.db"))
            try {
                val service = FixtureService()
                val store = library.enrichment
                val draft = SeriesDraft("Private title", favorite = true, note = "Private note")
                val ref = MediaRef(MediaKind.SERIES, runBlocking { library.series.addSeries(draft) })
                runComposeUiTest {
                    setContent {
                        MomentlyTheme { MetadataPanel(ref, draft.title, store, service) { null } }
                    }

                    fun awaitTag(tag: String) {
                        waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                            onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
                        }
                    }
                    fun action(tag: String) {
                        awaitTag(tag)
                        onNodeWithTag(tag).performScrollTo().performClick()
                    }

                    awaitTag("metadataOpen")
                    onNodeWithTag("metadataOpen").performClick()
                    onNodeWithTag("metadataQuery").assertExists()
                    assertEquals(0, service.searches)
                    action("metadataSearch")
                    awaitTag("metadataLink-123")
                    assertEquals(1, service.searches)
                    assertTrue(runBlocking { store.links(ref).first().isEmpty() })
                    action("metadataLink-123")
                    awaitTag("metadataUnlink-123")
                    onNodeWithTag("metadataClose").performClick()
                    onNodeWithTag("artworkOpen").performClick()
                    awaitTag("artworkTVmaze")
                    assertEquals(0, service.downloads)
                    action("artworkTVmaze")
                    awaitTag("artworkApply")
                    assertNull(runBlocking { store.artwork(ref).first() })
                    action("artworkApply")
                    awaitTag("artworkThumbnail")
                    onNodeWithTag("artworkOpen").performClick()
                    action("artworkClear")
                    awaitTag("metadataConfirm")
                    assertNotNull(runBlocking { store.artwork(ref).first()?.bytes })
                    onNodeWithTag("metadataConfirm").performClick()
                    awaitTag("metadataNotice")
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("artworkThumbnail").fetchSemanticsNodes().isEmpty()
                    }
                    assertEquals(1, service.downloads)
                    runBlocking {
                        val cover = assertNotNull(store.artwork(ref).first())
                        assertEquals(service.result.imageUrl, cover.url)
                        assertNull(cover.bytes)
                        assertEquals(service.result, store.links(ref).first().single())
                        assertEquals(draft, library.series.entries.first().single().details)
                    }
                }
            } finally {
                library.close()
            }
        } finally {
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun newMovieUsesExplicitDraftSelectionAndCommitsOnlyOnSave() {
        val folder = Files.createTempDirectory("momently-movie-lookup")
        val library = openMediaLibrary(folder.resolve("library.db"))
        try {
            val candidate = MetadataCandidate(ProviderId.WIKIDATA, "Q1", "A Film", "Description", "en",
                "https://www.wikidata.org/wiki/Q1")
            val service = object : MetadataService by FixtureService() {
                override suspend fun search(
                    provider: ProviderId, kind: MediaKind, query: String, language: String,
                ): List<MetadataCandidate> {
                    assertEquals(MediaKind.MOVIE, kind)
                    assertEquals(ProviderId.WIKIDATA, provider)
                    assertEquals("Film", query)
                    return listOf(candidate)
                }
            }
            val files = object : BackupFiles, FontFiles by NoFontFiles {
                override suspend fun save(text: String, format: ExportFormat) = false
                override suspend fun open(): String? = null
                override suspend fun saveImage(bytes: ByteArray): Boolean = error("Unexpected image export")
                override suspend fun openImage(): ByteArray? = null
            }
            val sources = EntrySources(library.enrichment, service, files)
            val saved = java.util.concurrent.atomic.AtomicReference<String>()
            runComposeUiTest {
                setContent {
                    CompositionLocalProvider(LocalSources provides sources) {
                        MomentlyTheme {
                            MovieEditor(library.movies, emptyList(), Editor.New, null, null, {}, saved::set)
                        }
                    }
                }
                onNodeWithTag("movieLookup").performClick()
                onNodeWithTag("metadataQuery").performTextInput("Film")
                onNodeWithTag("metadataTMDB").performScrollTo().performClick()
                onNodeWithTag("tmdbSetup").assertExists()
                onNodeWithTag("tmdbToken").assertDoesNotExist()
                onNodeWithTag("metadataProvider-WIKIDATA").performScrollTo().performClick()
                onNodeWithTag("metadataSearch").performScrollTo().performClick()
                onNodeWithTag("pickMovie-Q1").performScrollTo().performClick()
                onNodeWithTag("movieTitle").assertTextContains("A Film")
                assertTrue(runBlocking { library.movies.entries.first().isEmpty() })
                onNodeWithTag("save").performScrollTo().performClick()
                waitUntil(timeoutMillis = 10_000) { saved.get() != null }
                val ref = MediaRef(MediaKind.MOVIE, saved.get())
                assertEquals(candidate, runBlocking { library.enrichment.links(ref).first().single() })
            }
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun musicNeedsReleaseSelectionAndPermissionBeforeCaching() {
        val folder = Files.createTempDirectory("momently-music-art")
        val library = openMediaLibrary(folder.resolve("library.db"))
        try {
            val store = library.enrichment
            val recording = "738ce955-61a0-4202-bef5-e0d23dc2f9e6"
            val release = ReleaseCover("76df3287-6cda-33eb-8e9a-044b5e15ffdd", "Album", "US")
            val ref = MediaRef(MediaKind.MUSIC, runBlocking { library.music.addSong(SongDraft("Song", "Artist")) })
            runBlocking {
                store.link(ref, MetadataCandidate(ProviderId.MUSICBRAINZ, recording, "Title", "Artist", "und",
                    "https://musicbrainz.org/recording/$recording"))
            }
            val fixture = FixtureService()
            val service = object : MetadataService by fixture {
                override suspend fun releaseCovers(recordingId: String): List<ReleaseCover> {
                    assertEquals(recording, recordingId)
                    return listOf(release)
                }
            }
            runComposeUiTest {
                setContent {
                    MomentlyTheme { MetadataPanel(ref, "Song", store, service) { null } }
                }
                fun await(tag: String) {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
                    }
                }
                await("artworkOpen")
                onNodeWithTag("artworkOpen").performClick()
                onNodeWithTag("artworkReleases").performScrollTo().performClick()
                assertEquals(0, fixture.downloads)
                onNodeWithTag("artworkRelease-" + release.releaseId).performScrollTo().performClick()
                await("artworkRights")
                onNodeWithTag("artworkApply").assertIsNotEnabled()
                assertNull(runBlocking { store.artwork(ref).first() })
                onNodeWithTag("artworkRights").performScrollTo().performClick()
                onNodeWithTag("artworkApply").performScrollTo().performClick()
                await("artworkThumbnail")
                assertEquals(release.imageUrl, runBlocking { store.artwork(ref).first()?.url })
                assertEquals(1, fixture.downloads)
            }
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }
}
