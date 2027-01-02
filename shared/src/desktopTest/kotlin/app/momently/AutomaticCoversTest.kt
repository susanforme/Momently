package app.momently

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import app.momently.data.openMediaLibrary
import app.momently.data.providers.SteamPosterSource
import app.momently.data.providers.steamCover
import app.momently.media.*
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import javax.imageio.ImageIO
import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

@OptIn(ExperimentalTestApi::class)
class AutomaticCoversTest {
    private class Preferences : AppearanceStore {
        private val prefs = mutableMapOf<String, String>()
        override fun read(key: String) = prefs[key]
        override fun write(key: String, value: String) { prefs[key] = value }
    }

    private class Images : MetadataService {
        val calls = CopyOnWriteArrayList<ArtworkSource>()
        val bytes = ByteArrayOutputStream().apply {
            val image = BufferedImage(48, 72, BufferedImage.TYPE_INT_RGB)
            for (x in 0 until image.width) for (y in 0 until image.height) image.setRGB(x, y, 0xff0077)
            ImageIO.write(image, "png", this)
        }.toByteArray()
        var before: suspend () -> Unit = {}
        var lookup: suspend (MediaKind, ProviderId, String, String) -> String? = { _, _, _, _ -> null }
        override suspend fun defaultPoster(kind: MediaKind, provider: ProviderId, id: String, language: String) =
            lookup(kind, provider, id, language)
        override suspend fun download(source: ArtworkSource, url: String): Artwork {
            calls.add(source)
            before()
            return inspectArtwork(bytes, source, url).copy(expiresAtMillis = System.currentTimeMillis() + 1_200_000)
        }
        override suspend fun search(provider: ProviderId, kind: MediaKind, query: String, language: String) =
            error("Never send local titles to a provider")
    }

    private val tv = MetadataCandidate(ProviderId.TVMAZE, "42", "Series", "", "und",
        "https://www.tvmaze.com/shows/42", "https://static.tvmaze.com/uploads/images/medium_portrait/1/2.jpg")

    @Test fun enabledWikiDoesNotAuthorizeSteamCoverDownloads() = runBlocking {
        val root = Files.createTempDirectory("steam-cover-preferences")
        val library = openMediaLibrary(root.resolve("library.db"))
        try {
            val images = Images()
            val sources = EntrySources(library.enrichment, images, NoDocuments)
            val id = library.games.saveGame(null, GameDraft("Game"), GamePage.Steam.resolve("620"))
            val ref = MediaRef(MediaKind.GAME, id)
            assertNull(sources.loadCover(ref, setOf(ProviderId.WIKIDATA)))
            assertTrue(images.calls.isEmpty())
            assertNotNull(sources.loadCover(ref, setOf(ProviderId.STEAM)))
            assertEquals(listOf(ArtworkSource.STEAM), images.calls.toList())
        } finally {
            library.close()
            root.toFile().deleteRecursively()
        }
    }

    @Test fun visibleCardsFillWithoutOpeningDetailsAndFollowANewLink() {
        val root = Files.createTempDirectory("shelf-posters")
        val path = root.resolve("library.db")
        var library = openMediaLibrary(path)
        val images = Images()
        val sources = EntrySources(library.enrichment, images, NoDocuments)
        val prefs = Preferences()
        val settings = AppearanceState(prefs)
        val refs = runBlocking {
            val movie = MetadataCandidate(ProviderId.TMDB, "1", "Film", "", "en-US",
                "https://www.themoviedb.org/movie/1", "https://image.tmdb.org/t/p/w342/film.jpg", ScreenInfo())
            listOf(
                MediaRef(MediaKind.MOVIE, library.movies.addMovie("Film", null, null, null, movie)),
                MediaRef(MediaKind.SERIES, library.series.addSeries(SeriesDraft("Series"))),
                MediaRef(MediaKind.GAME, library.games.saveGame(null, GameDraft("Game"), GamePage.Steam.resolve("620"))),
            )
        }
        try {
            settings.data.chooseAutoCovers(false)
            assertFalse(DataPreferences(prefs).autoCovers)
            runDesktopComposeUiTest(360, 160) {
                setContent {
                    CompositionLocalProvider(LocalSources provides sources, LocalAppearance provides settings) {
                        MomentlyTheme {
                            Row {
                                for (ref in refs) MediaArtwork(ref, "Local", Modifier.size(80.dp, 120.dp).testTag(ref.id))
                            }
                        }
                    }
                }
                mainClock.advanceTimeBy(500)
                waitForIdle()
                assertTrue(images.calls.isEmpty())
                runOnIdle { settings.data.chooseAutoCovers(true) }
                waitUntil(timeoutMillis = 10_000) { images.calls.size >= 2 }
                runBlocking { library.enrichment.link(refs[1], tv) }
                waitUntil(timeoutMillis = 10_000) {
                    refs.all { ref ->
                        val pixel = onNodeWithTag(ref.id).captureToImage().toPixelMap()[36, 40]
                        pixel.red > .95f && pixel.green < .05f
                    }
                }
            }
            assertEquals(3, images.calls.size)
            assertEquals(setOf(ArtworkSource.STEAM, ArtworkSource.TMDB, ArtworkSource.TVMAZE), images.calls.toSet())
            runBlocking { library.enrichment.removeArtwork(refs[1]) }
            library.close()
            library = openMediaLibrary(path)
            val next = EntrySources(library.enrichment, images, NoDocuments)
            runBlocking {
                for (ref in refs) {
                    assertNull(next.loadCover(ref, ref.kind.searchProviders().toSet()))
                    assertEquals(ref.kind != MediaKind.SERIES, library.enrichment.artwork(ref).first()?.bytes != null)
                }
            }
            assertEquals(3, images.calls.size)
        } finally {
            library.close()
            root.toFile().deleteRecursively()
        }
    }

    @Test fun missingAddressesAreRepairedByIdAndDoNotRefreshTheRestOfTheSnapshot() = runBlocking {
        val root = Files.createTempDirectory("missing-poster")
        val library = openMediaLibrary(root.resolve("library.db"))
        try {
            val film = MetadataCandidate(ProviderId.TMDB, "82", "Original", "Original text", "zh-CN",
                "https://www.themoviedb.org/movie/82", screen = ScreenInfo(complete = true, minutes = 89))
            val address = "https://image.tmdb.org/t/p/w342/film.jpg"
            val movie = MediaRef(MediaKind.MOVIE, library.movies.addMovie("My title", null, null, null, film))
            val series = MediaRef(MediaKind.SERIES, library.series.addSeries(SeriesDraft("My series"), tv.copy(imageUrl = null)))
            val images = Images()
            val sources = EntrySources(library.enrichment, images, NoDocuments)
            images.lookup = { kind, provider, id, language ->
                assertEquals(MediaKind.MOVIE, kind)
                assertEquals(ProviderId.TMDB, provider)
                assertEquals("82", id)
                assertEquals("zh-CN", language)
                address
            }
            sources.loadCover(movie, setOf(ProviderId.TMDB))
            assertEquals(film.copy(imageUrl = address), library.enrichment.links(movie).first().single())
            assertEquals("My title", library.movies.entries.first().single().title)
            assertEquals(address, library.enrichment.artwork(movie).first()?.url)
            images.lookup = { _, _, _, _ ->
                library.enrichment.unlink(series, ProviderId.TVMAZE)
                tv.imageUrl
            }
            assertFailsWith<app.momently.data.CoverChanged> {
                sources.loadCover(series, setOf(ProviderId.TVMAZE))
            }
            assertNull(library.enrichment.artwork(series).first())
            assertEquals(listOf(ArtworkSource.TMDB), images.calls.toList())
        } finally {
            library.close()
            root.toFile().deleteRecursively()
        }
        Unit
    }

    @Test fun subscribingToTheArtworkWhileSavingAPosterDoesNotLoseTheWrite() = runBlocking {
        val root = Files.createTempDirectory("cover-observers")
        val library = openMediaLibrary(root.resolve("library.db"))
        try {
            val ref = MediaRef(MediaKind.SERIES, library.series.addSeries(SeriesDraft("Series"), tv))
            val images = Images()
            val sources = EntrySources(library.enrichment, images, NoDocuments)
            val started = CompletableDeferred<Unit>()
            images.before = { started.complete(Unit) }
            coroutineScope {
                val observers = List(3) {
                    launch(Dispatchers.Default) {
                        started.await()
                        repeat(12) { library.enrichment.artwork(ref).first() }
                    }
                }
                try {
                    assertNotNull(sources.loadCover(ref, setOf(ProviderId.TVMAZE)))
                } finally {
                    started.cancel()
                }
                observers.joinAll()
            }
            assertEquals(ArtworkSource.TVMAZE, library.enrichment.artwork(ref).first()?.source)
            assertEquals(1, images.calls.size)
        } finally {
            library.close()
            root.toFile().deleteRecursively()
        }
        Unit
    }

    @Test fun concurrentViewsShareTheCacheAndTheUserAlwaysWins() = runBlocking {
        val root = Files.createTempDirectory("shelf-collision")
        val library = openMediaLibrary(root.resolve("library.db"))
        try {
            val ref = MediaRef(MediaKind.SERIES, library.series.addSeries(SeriesDraft("Series"), tv))
            val images = Images()
            val sources = EntrySources(library.enrichment, images, NoDocuments)
            assertNull(sources.loadCover(ref, setOf(ProviderId.TMDB)))
            val enabled = setOf(ProviderId.TVMAZE)
            images.before = { delay(50) }
            val results = List(5) { async { sources.loadCover(ref, enabled) } }.awaitAll()
            assertEquals(1, results.count { it != null })
            assertEquals(1, images.calls.size)
            library.enrichment.clearCache()
            images.before = { library.enrichment.setArtwork(ref, inspectArtwork(images.bytes)) }
            assertFailsWith<app.momently.data.CoverChanged> { sources.loadCover(ref, enabled) }
            assertEquals(ArtworkSource.FILE, library.enrichment.artwork(ref).first()?.source)
            assertEquals(2, images.calls.size)
        } finally {
            library.close()
            root.toFile().deleteRecursively()
        }
        Unit
    }

    @Test fun firstSteamDownloadUsesThePreferredCapsuleWithoutShowingTheDefaultFirst() = runBlocking {
        val root = Files.createTempDirectory("steam-first-cover")
        val library = openMediaLibrary(root.resolve("library.db"))
        try {
            val images = Images()
            val localized = checkNotNull(steamCover("620")).replace(".jpg", "_schinese.jpg")
            val api = object : MetadataService by images, SteamPosterSource {
                override suspend fun chinesePoster(appId: String) = localized
            }
            val id = library.games.saveGame(null, GameDraft("Game"), GamePage.Steam.resolve("620"))
            val ref = MediaRef(MediaKind.GAME, id)
            val sources = EntrySources(library.enrichment, api, NoDocuments)
            assertEquals(localized, sources.loadCover(ref, setOf(ProviderId.STEAM), "zh-Hans")?.url)
            assertEquals(localized, library.enrichment.artwork(ref).first()?.url)
            assertEquals(listOf(ArtworkSource.STEAM), images.calls.toList())
        } finally {
            library.close()
            root.toFile().deleteRecursively()
        }
    }

    @Test fun existingSteamPosterFollowsMetadataLanguageWithoutChangingInterfaceLanguage() {
        val root = Files.createTempDirectory("localized-steam")
        val library = openMediaLibrary(root.resolve("library.db"))
        val images = Images()
        val standard = checkNotNull(steamCover("620"))
        val localized = standard.replace(".jpg", "_schinese.jpg")
        val api = object : MetadataService by images, SteamPosterSource {
            override suspend fun chinesePoster(appId: String) = localized
        }
        val sources = EntrySources(library.enrichment, api, NoDocuments)
        val settings = AppearanceState(Preferences().apply {
            write("language.ui", "en")
            write("language.metadata", "zh")
        })
        try {
            val store = library.enrichment
            val ref = runBlocking {
                val id = library.games.saveGame(null, GameDraft("Game"), GamePage.Steam.resolve("620"))
                MediaRef(MediaKind.GAME, id).also {
                    store.setArtwork(it, inspectArtwork(images.bytes, ArtworkSource.STEAM, standard))
                }
            }
            runDesktopComposeUiTest(360, 160) {
                setContent {
                    CompositionLocalProvider(LocalSources provides sources, LocalAppearance provides settings) {
                        MomentlyTheme { MediaArtwork(ref, "Game", Modifier.size(80.dp, 120.dp)) }
                    }
                }
                fun awaitUrl(url: String) = waitUntil(timeoutMillis = 10_000) {
                    runBlocking { store.artwork(ref).first()?.url == url }
                }
                awaitUrl(localized)
                runOnIdle { settings.selectMetadataLanguage(LanguageChoice.English) }
                awaitUrl(standard)
                runOnIdle { settings.selectMetadataLanguage(LanguageChoice.Chinese) }
                awaitUrl(localized)
            }
            assertEquals(listOf(ArtworkSource.STEAM), images.calls.toList())
        } finally {
            library.close()
            root.toFile().deleteRecursively()
        }
    }
}
