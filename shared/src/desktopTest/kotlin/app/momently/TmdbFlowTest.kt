package app.momently

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import javax.imageio.ImageIO
import java.awt.image.BufferedImage
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class TmdbFlowTest {
    private class Preferences : AppearanceStore {
        val values = mutableMapOf<String, String>()
        override fun read(key: String) = values[key]
        override fun write(key: String, value: String) { values[key] = value }
    }

    private class Catalog : MetadataService {
        var connected = false
        var creator = "Director"
        override suspend fun hasTmdbToken() = connected
        override suspend fun connectTmdb(token: String) {
            check(token == "a".repeat(64))
            connected = true
        }
        override suspend fun disconnectTmdb() { connected = false }
        override suspend fun search(provider: ProviderId, kind: MediaKind, query: String, language: String): List<MetadataCandidate> {
            check(connected && provider == ProviderId.TMDB)
            val movie = kind == MediaKind.MOVIE
            val route = if (movie) "movie" else "tv"
            return listOf(MetadataCandidate(provider, "42", if (movie) "星际穿越" else "星际迷航", "An expedition.",
                "zh-CN", "https://www.themoviedb.org/$route/42", "https://image.tmdb.org/t/p/w342/example.jpg",
                ScreenInfo(if (movie) "Interstellar" else "Star Trek", "2014-11-07", 120, 87)))
        }
        override suspend fun tmdbDetails(kind: MediaKind, selected: MetadataCandidate) =
            selected.copy(screen = selected.screen!!.copy(complete = true, creators = creator, genres = "Drama",
                minutes = 169, cast = "Example", countries = "US", language = "en", aliases = listOf("Alias"),
                seasonIndex = if (kind == MediaKind.SERIES) listOf(ScreenSeason("60", 0, "Specials", 1)) else emptyList()))
        override suspend fun tmdbSeason(selected: MetadataCandidate, season: ScreenSeason) =
            ScreenSeasonDetails(selected.externalId, season, "", listOf(
                ScreenEpisode("61", 1, "Prologue", null, "A test", 10, "Director", "Guest", null)), 0)
        override suspend fun tmdbImages(kind: MediaKind, selected: MetadataCandidate) = listOf(
            ScreenImage(ArtworkRole.LOGO, "en", 80, 120, "https://image.tmdb.org/t/p/w92/logo.png", selected.sourceUrl))
        override suspend fun tmdbPreview(image: ScreenImage) = download(ArtworkSource.TMDB, image.url)
        override suspend fun download(source: ArtworkSource, url: String): Artwork {
            check(source == ArtworkSource.TMDB)
            val image = BufferedImage(80, 120, BufferedImage.TYPE_INT_RGB)
            val bytes = ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
            return inspectArtwork(bytes, source, url).copy(expiresAtMillis = System.currentTimeMillis() + 60_000)
        }
    }

    @Test
    fun confirmedSeriesPosterLoadsEvenWhenCreditsFail() {
        val folder = Files.createTempDirectory("tmdb-partial")
        val library = openMediaLibrary(folder.resolve("test.db"))
        val catalog = Catalog().apply { connected = true }
        var attempted = false
        val offlineDetails = object : MetadataService by catalog {
            override suspend fun tmdbDetails(kind: MediaKind, selected: MetadataCandidate): MetadataCandidate {
                attempted = true
                throw ProviderBusyException()
            }
        }
        try {
            val ref = runBlocking {
                val match = catalog.search(ProviderId.TMDB, MediaKind.SERIES, "Star Trek", "zh").single()
                MediaRef(MediaKind.SERIES, library.series.addSeries(SeriesDraft("Personal title"), match))
            }
            runComposeUiTest {
                val settings = AppearanceState(Preferences()).apply { data.chooseAutoCovers(false) }
                val sources = EntrySources(library.enrichment, offlineDetails, NoDocuments)
                setContent {
                    CompositionLocalProvider(LocalSources provides sources, LocalAppearance provides settings) {
                        MomentlyTheme { TmdbRecord(ref) }
                    }
                }
                waitUntil(conditionDescription = "failed details", timeoutMillis = 10000) { attempted }
                assertNull(runBlocking { library.enrichment.artwork(ref).first() })
                runOnIdle { settings.data.chooseAutoCovers(true) }
                waitUntil(conditionDescription = "saved series poster", timeoutMillis = 10000) {
                    runBlocking { library.enrichment.artwork(ref).first()?.bytes != null }
                }
                runBlocking {
                    assertEquals(ArtworkSource.TMDB, library.enrichment.artwork(ref).first()?.source)
                    assertEquals(false, library.enrichment.links(ref).first().single().screen?.complete)
                    assertEquals("Personal title", library.series.entries.first().single().details.title)
                }
            }
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun configureOnceAddMovieAndSeriesWithPostersAndDisconnect() {
        val folder = Files.createTempDirectory("tmdb-flow")
        val library = openMediaLibrary(folder.resolve("test.db"))
        val catalog = Catalog()
        val storage = Preferences()
        try {
            runComposeUiTest {
                var category by mutableStateOf(MediaKind.MOVIE)
                var settings by mutableStateOf(AppearanceState(storage))
                val sources = EntrySources(library.enrichment, catalog, NoDocuments)
                setContent {
                    CompositionLocalProvider(LocalSources provides sources, LocalAppearance provides settings,
                        LocalShellCompact provides (category == MediaKind.MOVIE)) {
                        MomentlyTheme {
                            if (category == MediaKind.MOVIE)
                                RecordFeed(library.movies.entries) { MovieShelf(library.movies, it, null) }
                            else SeriesShelf(library.series, null)
                        }
                    }
                }
                fun node(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                node("addMovie").performClick()
                node("addSettings").performClick()
                node("tmdbConnect").performScrollTo().performClick()
                node("tmdbToken").performScrollTo().performTextInput("a".repeat(64))
                node("tmdbSubmit").performScrollTo().performClick()
                node("tmdbSaved")
                assertFalse(storage.values.values.contains("a".repeat(64)))
                node("addBack").performClick()
                for (kind in listOf(MediaKind.MOVIE, MediaKind.SERIES)) {
                    val movie = kind == MediaKind.MOVIE
                    if (!movie) {
                        runOnIdle {
                            settings = AppearanceState(storage)
                            category = kind
                        }
                        node("addEntry").performClick()
                    }
                    assertEquals(kind.searchProviders(), settings.data[kind])
                    node("addQuery").performTextInput(if (movie) "Interstellar" else "Star Trek")
                    node("addSearchNow").performScrollTo().performClick()
                    node("addResult-42").performScrollTo().performClick()
                    node("entrySource")
                    onAllNodesWithTag("tmdbScore")[0].assertTextContains("8.7", substring = true)
                    if (movie) {
                        node("editAddDetails").performScrollTo().performClick()
                        node("movieOriginalTitle").assertTextContains("Interstellar")
                        node("movieSynopsis").assertTextContains("An expedition.")
                        node("movieDirectors").performScrollTo().performTextReplacement("Personal correction")
                        node("editAddDetails").performScrollTo().performClick()
                    }
                    node(if (movie) "save" else "saveEntry").performClick()
                    node("tmdbRecord")
                    val ref = runBlocking { library.management.entries.first().single { it.ref.kind == kind }.ref }
                    waitUntil(conditionDescription = "automatic poster", timeoutMillis = 10000) {
                        runBlocking { library.enrichment.artwork(ref).first()?.bytes != null }
                    }
                    assertEquals("Director", runBlocking { library.enrichment.links(ref).first().single().screen?.creators })
                    val facts = hasAnyAncestor(hasTestTag("tmdbRecord")) and hasText("Drama", substring = true)
                    waitUntil(conditionDescription = "TMDB facts", timeoutMillis = 10000) {
                        onAllNodes(facts).fetchSemanticsNodes().isNotEmpty()
                    }
                    onNode(facts).assertTextContains("49", substring = true)
                    if (movie) {
                        node("tmdbGallery").performScrollTo().performClick()
                        node("tmdbImage-LOGO").performClick()
                        node("tmdbImagePreview")
                        node("tmdbCloseCatalog").performClick()
                        assertEquals("https://image.tmdb.org/t/p/w342/example.jpg",
                            runBlocking { library.enrichment.artwork(ref).first()?.url })
                        catalog.creator = "Updated"
                        node("tmdbRefresh").performScrollTo().performClick()
                        node("tmdbApply").performScrollTo()
                        assertEquals("Director", runBlocking { library.enrichment.links(ref).first().single().screen?.creators })
                        node("tmdbApply").performClick()
                        waitUntil(timeoutMillis = 10000) {
                            runBlocking { library.enrichment.links(ref).first().single().screen?.creators == "Updated" }
                        }
                        catalog.creator = "Director"
                    } else {
                        node("tmdbSeasons").performScrollTo().performClick()
                        node("tmdbSeason-0").performClick()
                        node("tmdbEpisode-61").assertTextContains("Prologue", substring = true)
                        node("tmdbCloseCatalog").performClick()
                        assertTrue(runBlocking { library.series.entries.first().single().seasons.isEmpty() })
                    }
                }
                val movie = runBlocking { library.movies.entries.first().single() }
                assertEquals(2014, movie.year)
                assertEquals("Personal correction", movie.details.directors)
                assertEquals("", movie.details.synopsis)
                assertNull(movie.rating)
                assertNull(runBlocking { library.series.entries.first().single().details.rating })
                runOnIdle { category = MediaKind.MOVIE }
                node("addMovie").performClick()
                node("addQuery").performTextInput("Interstellar")
                node("addSearchNow").performScrollTo().performClick()
                node("linkedEdition-42").performScrollTo().performClick()
                node("editionName").performTextInput("Cinema")
                node("tmdbEditionLength").assertTextContains("49", substring = true).performScrollTo().performClick()
                node("editionLength").assertTextContains("169")
                node("saveEdition").performScrollTo().performClick()
                waitUntil(timeoutMillis = 10000) {
                    runBlocking { library.movies.entries.first().single().editions.size == 1 }
                }
                val edition = runBlocking { library.movies.entries.first().single().editions.single() }
                assertNotEquals("42", edition.id)
                assertEquals(169, edition.details.runtimeMinutes)
                node("movieBack").performClick()
                node("addMovie").performClick()
                node("addSettings").performClick()
                node("tmdbDisconnect").performScrollTo().performClick()
                node("tmdbSubmit").performScrollTo().performClick()
                waitUntil(timeoutMillis = 10000) {
                    !catalog.connected && runBlocking {
                        library.enrichment.links(MediaRef(MediaKind.MOVIE, movie.id)).first().isEmpty()
                    }
                }
                assertEquals(2, runBlocking { library.management.entries.first().size })
                assertEquals(MediaKind.SERIES.searchProviders(), AppearanceState(storage).data[MediaKind.SERIES])
            }
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }
}
