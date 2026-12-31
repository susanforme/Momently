package app.momently

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class DuplicateEntryTest {
    @Test
    fun matchingUsesAllIdentityFieldsAndNeverTreatsBlankAsAWildcard() {
        val games = listOf(Game("a", GameDraft("Ice", "PC", "Gold"), emptyList()))
        assertNotNull(duplicateGame(games, " ice ", "pc", " gold"))
        assertNull(duplicateGame(games, "Ice", "Switch", "Gold"))
        assertNull(duplicateGame(games, "Ice", "PC", ""))
        val entries = listOf(SeriesEntry("b", SeriesDraft("Ice"), emptyList()))
        assertNotNull(duplicateSeries(entries, " ICE "))
        assertNull(duplicateSeries(entries, "Ice II"))
        val song = SongDraft("Ice", "Band", "Album", track = 4, disc = 1)
        val songs = listOf(Song("c", song, emptyList(), "d", "e"))
        assertNotNull(duplicateSong(songs, song.copy(title = " ice ", artist = "band", note = "New")))
        for (other in listOf(song.copy(disc = null), song.copy(track = 3), song.copy(artist = "Solo"),
            song.copy(album = "Live"), song.copy(title = "Ice live"))) {
            assertNull(duplicateSong(songs, other))
        }
    }

    @Test
    fun editingExcludesSelfAndOnlySuppressesTextPrompts() {
        val movie = Movie("existing", "星际穿越", 2014, null, emptyList(),
            details = MovieInfo(originalTitle = "Interstellar"))
        val draft = WorkKey(MediaKind.MOVIE, "Inter stellar", year = 2014)
        val entries = listOf(movie)
        val normal = DuplicateContext()
        assertNotNull(duplicateMovie(entries, draft, normal))
        assertNull(duplicateMovie(entries, draft.copy(year = 2017), normal))
        assertNull(duplicateMovie(entries, draft, normal.copy(editedId = movie.id)))
        val quiet = DuplicateContext(policy = MatchPolicy(ask = false))
        assertNull(duplicateMovie(entries, draft, quiet))
        val identity = quiet.copy(
            external = mapOf(MediaRef(MediaKind.MOVIE, movie.id) to mapOf(ProviderId.TMDB to "157336")),
            source = MetadataCandidate(ProviderId.TMDB, "157336", "Another title", "", "en", ""),
        )
        assertTrue(assertNotNull(duplicateMovie(entries, draft.copy(title = "Another title"), identity)).blocked)
    }

    @Test
    fun openingExistingMovieFromAliasPromptDoesNotSaveTheDraft() {
        val folder = Files.createTempDirectory("momently-duplicate-movie")
        val library = openMediaLibrary(folder.resolve("library.db"))
        try {
            val id = runBlocking {
                library.movies.addMovie("星际穿越", 2014, null, null, details = MovieInfo(originalTitle = "Interstellar"))
            }
            runComposeUiTest {
                setContent { App(library, NoDocuments) }
                fun await(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                await("addMovie").performClick()
                await("addManual").performClick()
                await("movieTitle").performTextInput("Inter stellar")
                await("movieYear").performTextInput("2014")
                await("save").performScrollTo().performClick()
                await("duplicateOpen-" + id).performScrollTo().performClick()
                await("movieHeading").assertTextContains("星际穿越")
            }
            assertEquals(id, runBlocking { library.movies.entries.first().single().id })
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun returningToTheDraftPreservesInputAndOnlyExplicitKeepCreatesAnotherItem() {
        val folder = Files.createTempDirectory("momently-duplicate")
        val library = openMediaLibrary(folder.resolve("library.db"))
        try {
            runBlocking {
                library.games.saveGame(null, GameDraft("Ice", "PC", "Gold"))
                val show = library.series.addSeries(SeriesDraft("East"))
                library.series.recordEpisode(show, 1, 1, WatchDraft(null, "Preserve"))
                library.music.addSong(SongDraft("Spring", "Band", "Live", track = 4, disc = 1))
            }
            runComposeUiTest {
                setContent { App(library, NoDocuments) }
                fun await(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                fun fill(tag: String, value: String) = await(tag).performScrollTo().performTextReplacement(value)
                fun submit() = await("saveEntry").performScrollTo().performClick()
                fun closed() = waitUntil(conditionDescription = "entry saved", timeoutMillis = 10_000) {
                    onAllNodes(hasTestTag("saveEntry") or hasTestTag("duplicatePrompt")).fetchSemanticsNodes().isEmpty()
                }
                fun add(category: String) {
                    await(category).performClick()
                    await("addEntry").performClick()
                    await("addManual").performClick()
                }

                add("categoryGames")
                fill("gameTitle", "Ice")
                fill("gamePlatform", "PC")
                fill("gameEdition", "Gold")
                submit()
                await("duplicatePrompt")
                onNodeWithTag("saveEntry").assertDoesNotExist()
                await("duplicateContinue").assertIsFocused().performKeyInput { pressKey(Key.Escape) }
                await("gameEdition").assertTextContains("Gold")
                onNodeWithTag("duplicatePrompt").assertDoesNotExist()
                assertEquals(1, runBlocking { library.games.games.first().size })
                fill("gameEdition", "Deluxe")
                await("gameEdition").assertTextContains("Deluxe")
                submit()
                closed()

                await("entryBack").performClick()
                add("categorySeries")
                fill("seriesTitle", "East")
                submit()
                await("duplicateKeep").performScrollTo().performClick()
                closed()

                await("entryBack").performClick()
                add("categoryMusic")
                fill("musicTitle", "Spring")
                fill("musicArtist", "Band")
                fill("musicAlbum", "Live")
                fill("musicDisc", "1")
                fill("musicTrack", "4")
                submit()
                await("duplicateContinue").performScrollTo().performClick()
                await("musicArtist").assertTextContains("Band")
                fill("musicDisc", "2")
                submit()
                closed()
            }
            runBlocking {
                assertEquals(setOf("Gold", "Deluxe"), library.games.games.first().map { it.details.edition }.toSet())
                val shows = library.series.entries.first()
                assertEquals(2, shows.size)
                assertEquals(1, shows.sumOf { it.watchedCount })
                assertEquals(setOf(1, 2), library.music.songs.first().map { it.details.disc }.toSet())
            }
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }
}
