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

    @Test fun visibleCardsFillWithoutOpeningDetailsAndFollowANewLink() {
        val root = Files.createTempDirectory("shelf-posters")
        val path = root.resolve("library.db")
        val library = openMediaLibrary(path)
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
            val reopened = openMediaLibrary(path)
            try {
                val next = EntrySources(reopened.enrichment, images, NoDocuments)
                runBlocking {
                    for (ref in refs) {
                        assertNull(next.loadCover(ref, ref.kind.searchProviders().toSet()))
                        assertEquals(ref.kind != MediaKind.SERIES, reopened.enrichment.artwork(ref).first()?.bytes != null)
                    }
                }
                assertEquals(3, images.calls.size)
            } finally { reopened.close() }
        } finally {
            runCatching { library.close() }
            root.toFile().deleteRecursively()
        }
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
}
