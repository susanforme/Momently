package app.momently

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

@OptIn(ExperimentalTestApi::class)
class UnifiedAddTest {
    private class Memory : AppearanceStore {
        val saved = mutableMapOf<String, String>()
        var writable = true
        override fun read(key: String) = saved[key]
        override fun write(key: String, value: String) {
            check(writable)
            saved[key] = value
        }
    }

    @Test
    fun optInIsScopedDurableAndFailsClosed() {
        val store = Memory()
        val data = DataPreferences(store)
        assertFalse(data.automatic)
        assertTrue(MediaKind.entries.all { data[it] == it.searchProviders() })
        data.select(MediaKind.MUSIC, listOf(ProviderId.MUSICBRAINZ))
        data.setAuto(true)
        assertFailsWith<IllegalArgumentException> { data.select(MediaKind.MOVIE, listOf(ProviderId.TVMAZE)) }
        store.saved["data.MOVIE"] = "TVMAZE"
        val next = DataPreferences(store)
        assertTrue(next.automatic)
        assertEquals(listOf(ProviderId.MUSICBRAINZ), next[MediaKind.MUSIC])
        assertTrue(next[MediaKind.MOVIE].isEmpty())
        store.writable = false
        next.select(MediaKind.GAME, listOf(ProviderId.WIKIDATA))
        assertEquals(listOf(ProviderId.WIKIDATA), next[MediaKind.GAME])
        assertTrue(next.failed)
        next.select(MediaKind.MUSIC, emptyList())
        assertTrue(next[MediaKind.MUSIC].isEmpty())
    }

    @Test
    fun selectedOrderPersistsAndOfflineDoesNotRevertToAll() {
        val store = Memory()
        val kind = MediaKind.SERIES
        val order = kind.searchProviders().reversed()
        DataPreferences(store).select(kind, order + order)
        assertEquals(order, DataPreferences(store)[kind])
        DataPreferences(store).select(kind, emptyList())
        assertTrue(DataPreferences(store)[kind].isEmpty())
    }

    @Test
    fun sourcesKeepOrderAcrossFallbackFailuresAndOverlappingIds() = runBlocking {
        val calls = CopyOnWriteArrayList<String>()
        var connected = false
        val service = object : MetadataService {
            override suspend fun hasTmdbToken() = connected
            override suspend fun search(
                provider: ProviderId, kind: MediaKind, query: String, language: String,
            ): List<MetadataCandidate> {
                calls += "$provider-$language"
                if (provider == ProviderId.WIKIDATA && language == "zh") return emptyList()
                if (provider == ProviderId.TMDB) error("Unavailable")
                if (provider == ProviderId.WIKIDATA) kotlinx.coroutines.delay(10)
                val match = catalogs.getValue(kind).copy(provider = provider)
                return listOf(match, match)
            }
            override suspend fun download(source: ArtworkSource, url: String): Artwork = error("Unexpected download")
        }
        val kind = MediaKind.SERIES
        val order = kind.searchProviders().reversed()
        val results = service.searchSelected(order, kind, "Ocean", "zh")
        assertEquals(order.take(2), results.matches.map { it.candidate.provider })
        assertNull(results.error)
        assertEquals(setOf("WIKIDATA-zh", "WIKIDATA-en", "TVMAZE-zh"), calls.toSet())
        connected = true
        val partial = service.searchSelected(order, kind, "Ocean", "en")
        assertNotNull(partial.error)
        assertEquals(results.matches, partial.matches)
    }

    private val catalogs = mapOf(
        MediaKind.MOVIE to MetadataCandidate(ProviderId.WIKIDATA, "Q42", "Crossing", "Drama", "en",
            "https://www.wikidata.org/wiki/Q42"),
        MediaKind.GAME to MetadataCandidate(ProviderId.FREETOGAME, "15", "Snowfield", "PC", "en",
            "https://www.freetogame.com/snowfield", "https://www.freetogame.com/g/15/thumbnail.jpg"),
        MediaKind.SERIES to MetadataCandidate(ProviderId.TVMAZE, "24", "East", "Series", "und",
            "https://www.tvmaze.com/shows/24"),
        MediaKind.MUSIC to MetadataCandidate(ProviderId.MUSICBRAINZ, "1593ac88-15c8-4358-b269-582c6455b504",
            "Nightfall", "Artist", "und", "https://musicbrainz.org/recording/1593ac88-15c8-4358-b269-582c6455b504"),
    )

    private fun ComposeUiTest.await(tag: String): SemanticsNodeInteraction {
        waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
            onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
        return onNodeWithTag(tag)
    }

    @Test
    fun fourCategoriesConfirmBeforeWriteAndRestoreLocalFields() {
        val folder = Files.createTempDirectory("momently-add")
        val db = folder.resolve("library.db")
        val library = openMediaLibrary(db)
        val preferences = AppearanceState(Memory())
        val calls = CopyOnWriteArrayList<String>()
        val service = object : MetadataService {
            override suspend fun search(provider: ProviderId, kind: MediaKind, query: String, language: String) =
                listOf(catalogs.getValue(kind)).also {
                    assertEquals(it.single().provider, provider)
                    calls.add(query)
                }
            override suspend fun suggestions(provider: ProviderId, kind: MediaKind, query: String, language: String) =
                search(provider, kind, query, language).map { EntrySuggestion(it, "Solo", WikiFacts(platforms = listOf("PC"))) }
            override suspend fun wikiFacts(kind: MediaKind, itemId: String, language: String) =
                WikiFacts(directors = listOf("Director"), dates = listOf(LocalDate(0, 1, 1), LocalDate(2014, 11, 7)))
            override suspend fun download(source: ArtworkSource, url: String): Artwork = error("Unexpected image")
        }
        try {
            runComposeUiTest {
                var category by mutableStateOf(MediaKind.MOVIE)
                val sources = EntrySources(library.enrichment, service, NoDocuments)
                setContent {
                    CompositionLocalProvider(LocalSources provides sources, LocalAppearance provides preferences,
                        LocalShellCompact provides (category == MediaKind.MOVIE)) {
                        MomentlyTheme {
                            when (category) {
                                MediaKind.MOVIE -> RecordFeed(library.movies.entries) { MovieShelf(library.movies, it, null) }
                                MediaKind.GAME -> GameShelf(library.games, library.management, null)
                                MediaKind.SERIES -> SeriesShelf(library.series, null)
                                MediaKind.MUSIC -> MusicShelf(library.music, null)
                            }
                        }
                    }
                }
                for ((kind, match) in catalogs) {
                    runOnIdle {
                        category = kind
                        preferences.data.select(kind, if (kind == MediaKind.MOVIE) emptyList() else listOf(match.provider))
                    }
                    if (kind == MediaKind.MUSIC) await("musicSongs").performClick()
                    val film = kind == MediaKind.MOVIE
                    await(if (film) "addMovie" else "addEntry").performClick()
                    await("addQuery").performTextInput("Test" + kind.name)
                    if (film) {
                        await("addSettings").performClick()
                        await("data-MOVIE-WIKIDATA").performScrollTo().performClick()
                        await("dataAuto").performScrollTo().performClick()
                        await("addBack").performClick()
                        await("addQuery").assertTextContains("TestMOVIE")
                        await("addSearchNow").performClick()
                    }
                    await("addResult-" + match.externalId).performScrollTo().performClick()
                    await("entrySource")
                    await("addRecordHint")
                    assertTrue(runBlocking { library.management.entries.first().none { it.ref.kind == kind } })
                    await(if (film) "save" else "saveEntry").assertIsEnabled().performClick()
                    waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("unifiedAdd").fetchSemanticsNodes().isEmpty() }
                }
                assertEquals(catalogs.keys.map { "Test" + it.name }, calls.toList())
            }
        } finally {
            library.close()
        }
        val reopened = openMediaLibrary(db)
        try {
            runBlocking {
                val movie = reopened.movies.entries.first().single()
                assertEquals(2014, movie.year)
                assertEquals("Director", movie.details.directors)
                assertFalse(movie.watched)
                assertTrue(movie.watches.isEmpty())
                assertTrue(reopened.games.games.first().single().sessions.isEmpty())
                assertTrue(reopened.music.songs.first().single().listens.isEmpty())
                assertNull(movie.rating)
                assertEquals("PC", reopened.games.games.first().single().details.platform)
                assertEquals("Solo", reopened.music.songs.first().single().details.artist)
                assertEquals(0, reopened.series.entries.first().single().watchedCount)
                reopened.management.entries.first().forEach {
                    assertEquals(catalogs[it.ref.kind], reopened.enrichment.links(it.ref).first().single())
                }
            }
        } finally {
            reopened.close()
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun consecutiveAddsOnlyUndoTheLatestItem() {
        val folder = Files.createTempDirectory("momently-receipt")
        val library = openMediaLibrary(folder.resolve("test.db"))
        try {
            val receipt = AddReceipt()
            fun add(title: String) = MediaRef(MediaKind.MOVIE, runBlocking {
                library.movies.addMovie(title, null, null, null)
            })
            val first = add("First")
            val second = add("Second")
            runComposeUiTest {
                receipt.added(first)
                setContent { AddNotice(library, receipt, androidx.compose.ui.Modifier) {} }
                await("undoAdd")
                runOnIdle { receipt.added(second) }
                waitUntil(timeoutMillis = 10000) {
                    onAllNodesWithText("Second", substring = true).fetchSemanticsNodes().isNotEmpty()
                }
                await("undoAdd").performClick()
                waitUntil(timeoutMillis = 10000) {
                    runBlocking { library.movies.entries.first().map { it.id } == listOf(first.id) }
                }
            }
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun settingsAndAddShareOneSelectionAndUndoRestoresTheEmptyLibrary() {
        val folder = Files.createTempDirectory("momently-settings")
        val library = openMediaLibrary(folder.resolve("test.db"))
        val state = AppearanceState(Memory())
        try {
            runComposeUiTest {
                setContent {
                    CompositionLocalProvider(LocalAppearance provides state) { App(library, NoDocuments) }
                }
                await("librarySettings").performClick()
                await("appearanceProviders").performScrollTo().performClick()
                await("data-MOVIE-WIKIDATA").performScrollTo().assertIsOn()
                onNodeWithTag("sourceTab-providers").assertDoesNotExist()
                onNodeWithTag("uiLanguage").assertDoesNotExist()
                val language = state.uiLanguage
                await("metadataSwap").performScrollTo().performClick()
                runOnIdle {
                    assertEquals(language, state.uiLanguage)
                    assertNotEquals(LanguageChoice.Follow, state.metadataLanguage)
                }
                await("data-MOVIE-WIKIDATA").performScrollTo().performClick()
                runOnIdle { assertEquals(listOf(ProviderId.TMDB), state.data[MediaKind.MOVIE]) }
                await("data-MOVIE-all").performScrollTo().performClick()
                await("data-MOVIE-TMDB-down").performScrollTo().performClick()
                runOnIdle { assertEquals(MediaKind.MOVIE.searchProviders().reversed(), state.data[MediaKind.MOVIE]) }
                await("serverBack").performClick()
                await("appearanceTitle").assertHasNoClickAction()
                await("categoryMovies").assertIsEnabled().performClick()
                await("addMovie").performClick()
                await("addQuery").performTextInput("Offline draft")
                await("addSearchNow").assertIsEnabled()
                await("addManual").performClick()
                await("movieTitle").assertTextContains("Offline draft")
                await("save").performClick()
                await("undoAdd").performClick()
                waitUntil(timeoutMillis = 10000) {
                    runBlocking { library.management.entries.first().singleOrNull()?.trashed == true }
                }
                assertTrue(runBlocking { library.movies.entries.first().isEmpty() })
            }
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }
}
