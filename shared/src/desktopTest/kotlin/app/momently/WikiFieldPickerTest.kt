package app.momently

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

@OptIn(ExperimentalTestApi::class)
class WikiFieldPickerTest {
    private val source = MetadataCandidate(ProviderId.WIKIDATA, "Q102", "English name", "", "en",
        "https://www.wikidata.org/wiki/Q102")

    private inner class FactsService : MetadataService {
        val requests = mutableListOf<Pair<MediaKind, String>>()
        override suspend fun search(provider: ProviderId, kind: MediaKind, query: String, language: String) =
            listOf(source)

        override suspend fun download(source: ArtworkSource, url: String): Artwork = error("Unexpected image download")
        override suspend fun wikiFacts(kind: MediaKind, itemId: String, language: String): WikiFacts {
            assertEquals("Q102", itemId)
            requests.add(kind to language)
            if (requests.size == 1 && kind == MediaKind.MOVIE) throw ProviderBusyException()
            return WikiFacts(
                originalTitles = listOf("First name", "Second name"),
                genres = listOf("Drama", "Mystery"),
                developers = listOf("Dev"),
                publishers = listOf("Publisher"),
                platforms = listOf("PC", "Console"),
                dates = listOf(LocalDate(2000, 12, 28), LocalDate(2001, 1, 2)),
                directors = listOf("Creator"),
                cast = listOf("Actor"),
            )
        }
    }

    private fun ComposeUiTest.await(tag: String): SemanticsNodeInteraction {
        waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
            onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
        return onNodeWithTag(tag)
    }

    @Test
    fun newMovieUsesSelectedFieldsOnlyAfterRetryAndProtectsReleaseYear() {
        val folder = Files.createTempDirectory("momently-wiki-movie")
        val library = openMediaLibrary(folder.resolve("movies.db"))
        val service = FactsService()
        val sources = EntrySources(library.enrichment, service, NoDocuments)
        try {
            val saved = AtomicReference<String>()
            runComposeUiTest {
                setContent {
                    CompositionLocalProvider(LocalSources provides sources) {
                        MomentlyTheme {
                            MovieEditor(library.movies, emptyList(), Editor.New, null, null, {}, saved::set)
                        }
                    }
                }
                fun click(tag: String) = await(tag).performScrollTo().performClick()
                await("movieTitle").performTextInput("Personal title")
                await("movieYear").performTextInput("2001")
                click("movieLookup")
                click("metadataSearch")
                click("pickMovie-Q102")
                await("movieTitle").assertTextContains("Personal title")
                assertTrue(service.requests.isEmpty())
                click("wikiLoad")
                await("wikiError")
                click("wikiRetry")
                await("wiki-Premiere-0").assertIsNotEnabled()
                await("wikiYearConflict")
                await("wikiApply").assertIsNotEnabled()
                click("wiki-Original-1")
                click("wiki-Premiere-1")
                click("wiki-Genres-0")
                click("wiki-Genres-1")
                click("wiki-Directors-0")
                await("wikiApply").performClick()
                await("movieOriginalTitle").assertTextContains("Second name")
                await("moviePremiere").assertTextContains("2001-01-02")
                await("movieGenres").assertTextContains("Drama, Mystery")
                assertTrue(runBlocking { library.movies.entries.first().isEmpty() })
                click("save")
                waitUntil(timeoutMillis = 10_000) { saved.get() != null }
            }
            val movie = runBlocking { library.movies.entries.first().single() }
            assertEquals("Personal title", movie.title)
            assertEquals(2001, movie.year)
            assertEquals("Creator", movie.details.directors)
            assertEquals("", movie.details.cast)
            assertEquals(2, service.requests.size)
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun existingMovieKeepsPrivateAndManualFieldsWhenTheReviewIsCancelledAndReopened() {
        val folder = Files.createTempDirectory("momently-wiki-edit")
        val library = openMediaLibrary(folder.resolve("films.db"))
        try {
            val service = FactsService()
            val sources = EntrySources(library.enrichment, service, NoDocuments)
            val info = MovieInfo(directors = "Director of my cut", synopsis = "My synopsis", review = "Private review")
            val initial = runBlocking {
                library.movies.addMovie("My cut", 2001, 17, WatchDraft(null, "Private viewing"), source, info)
                library.movies.entries.first().single()
            }
            val saved = AtomicReference<String>()
            runComposeUiTest {
                setContent {
                    CompositionLocalProvider(LocalSources provides sources) {
                        MomentlyTheme {
                            MovieEditor(library.movies, listOf(initial), Editor.Metadata, initial, null, {}, saved::set)
                        }
                    }
                }
                fun click(tag: String) = await(tag).performScrollTo().performClick()
                click("movieInfoToggle")
                await("movieGenres").performScrollTo().performTextInput("Noir")
                click("wikiLoad")
                click("wikiRetry")
                await("wiki-Directors-0").assertIsNotEnabled()
                await("wiki-Genres-0").assertIsNotEnabled()
                click("wiki-Cast-0")
                await("wikiCancel").performClick()
                await("movieGenres").assertTextContains("Noir")
                click("wikiLoad")
                await("wiki-Cast-0").assertIsNotSelected()
                await("wikiApply").assertIsNotEnabled()
                click("wiki-Original-0")
                await("wikiApply").performClick()
                await("movieOriginalTitle").assertTextContains("First name")
                assertEquals(initial, runBlocking { library.movies.entries.first().single() })
                click("save")
                waitUntil(timeoutMillis = 10_000) { saved.get() == initial.id }
            }
            val expected = initial.copy(details = info.copy(originalTitle = "First name", genres = "Noir"))
            assertEquals(expected, runBlocking { library.movies.entries.first().single() })
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun linkedGamePreservesDeveloperAndMakesDateAndPlatformExplicit() {
        val folder = Files.createTempDirectory("momently-wiki-game")
        val library = openMediaLibrary(folder.resolve("games.db"))
        val service = FactsService()
        val sources = EntrySources(library.enrichment, service, NoDocuments)
        val initial = GameDraft("Local game", developer = "My studio")
        try {
            val id = runBlocking { library.games.saveGame(null, initial, source) }
            runComposeUiTest {
                setContent {
                    CompositionLocalProvider(LocalSources provides sources) {
                        MomentlyTheme { GameShelf(library.games, library.management, null) }
                    }
                }
                fun click(tag: String) = await(tag).performScrollTo().performClick()
                await("entry-$id").performClick()
                click("gameEdit")
                await("wikiLoad")
                assertTrue(service.requests.isEmpty())
                click("wikiLoad")
                click("wiki-Platform-0")
                await("wikiCancel").performClick()
                click("wikiLoad")
                await("wikiApply").assertIsNotEnabled()
                await("wiki-Developer-0").assertIsNotEnabled()
                click("wiki-Platform-0")
                click("wiki-Platform-1")
                await("wiki-Platform-0").assertIsNotSelected()
                click("wiki-Release-0")
                click("wiki-Release-1")
                await("wiki-Release-0").assertIsNotSelected()
                click("wiki-Publisher-0")
                await("wikiApply").performClick()
                await("gamePlatform").assertTextContains("Console")
                await("gameRelease").assertTextContains("2001-01-02")
                await("gameDeveloper").assertTextContains("My studio")
                assertEquals(initial, runBlocking { library.games.games.first().single().details })
                click("saveEntry")
                waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("saveEntry").fetchSemanticsNodes().isEmpty() }
            }
            val game = runBlocking { library.games.games.first().single() }
            assertEquals(initial.copy(platform = "Console", releaseDate = LocalDate(2001, 1, 2),
                publisher = "Publisher"), game.details)
            assertEquals(2, service.requests.size)
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }
}
