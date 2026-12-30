package app.momently

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class MovieAddTest {
    private fun ComposeUiTest.await(tag: String): SemanticsNodeInteraction {
        waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
            onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
        return onNodeWithTag(tag)
    }

    @Test
    fun compactCloseKeepsTheDraftAndReturningToWatchlistDoesNotLogAViewing() {
        val folder = Files.createTempDirectory("momently-new-film")
        val library = openMediaLibrary(folder.resolve("library.db"))
        try {
            runComposeUiTest {
                setContent { Box(Modifier.width(390.dp)) { App(library, NoDocuments) } }
                await("addMovie").performClick()
                await("addManual").performClick()
                await("unifiedAdd").assertIsDisplayed()
                await("movieWatchlist").assertIsSelected()
                await("movieTitle").performTextInput("Snowfall")
                await("movieYear").performTextInput("1999")
                await("movieRating").performTextInput("0")
                await("movieWatched").performScrollTo().performClick()
                await("movieStatusOnly").performScrollTo().assertIsDisplayed()
                await("firstViewingUnknown").assertIsSelected()
                await("firstViewingToday").performScrollTo().performClick()
                await("firstViewingToday").assertIsSelected()
                onNodeWithTag("watchNote").assertDoesNotExist()
                onNodeWithTag("watchDate").assertDoesNotExist()
                await("addBack").performClick()
                await("draftKeepEditing").performClick()
                await("movieWatched").assertIsSelected()
                await("movieWatchlist").performScrollTo().performClick()
                onNodeWithTag("watchNote").assertDoesNotExist()
                await("save").performScrollTo().performClick()
                await("movieHeading").assertTextContains("Snowfall")
                onNodeWithTag("librarySettings").assertDoesNotExist()
                await("movieBack").performClick()
                await("libraryModules").assertIsSelected()
            }
            val movie = runBlocking { library.movies.entries.first().single() }
            assertEquals(1999, movie.year)
            assertEquals(0, movie.rating)
            assertTrue(movie.watches.isEmpty())
            assertEquals(false, movie.watched)
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun explicitFirstViewingRequiresAValidDateAndSavesWithTheMovie() {
        val folder = Files.createTempDirectory("momently-first-viewing")
        val library = openMediaLibrary(folder.resolve("library.db"))
        try {
            runComposeUiTest {
                setContent { Box(Modifier.width(390.dp)) { App(library, NoDocuments) } }
                await("addMovie").performClick()
                await("addManual").performClick()
                await("movieTitle").performTextInput("The Shore")
                await("movieWatched").performScrollTo().performClick()
                await("firstViewingOther").performScrollTo().performClick()
                await("firstViewingDate").performScrollTo().performTextInput("2023-02-29")
                await("save").performScrollTo().performClick()
                await("firstViewingError").performScrollTo().assertIsDisplayed()
                assertTrue(runBlocking { library.movies.entries.first().isEmpty() })
                await("firstViewingDate").performScrollTo().performTextReplacement("2024-02-29")
                await("save").performScrollTo().performClick()
                await("movieHeading").assertTextContains("The Shore")
            }
            val movie = runBlocking { library.movies.entries.first().single() }
            assertEquals("2024-02-29", movie.watches.single().date.toString())
            assertEquals(false, movie.seenWithoutHistory)
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun desktopFormStartsOnTitleAndRejectsNonHalfPointScores() {
        val folder = Files.createTempDirectory("momently-film-rating")
        val library = openMediaLibrary(folder.resolve("library.db"))
        try {
            runComposeUiTest {
                setContent { MomentlyTheme { MovieEditor(library.movies, emptyList(), Editor.New, null, null, {}, {}) } }
                await("movieForm").assertWidthIsEqualTo(460.dp)
                await("movieTitle").assertIsFocused().performTextInput("East")
                await("movieRating").performTextInput("8.7")
                await("save").performScrollTo().performClick()
                await("movieTitle").assertTextContains("East")
                await("movieRating").assertTextContains("8.7")
                onNodeWithTag("movieRatingError").assertExists()
            }
            assertTrue(runBlocking { library.movies.entries.first().isEmpty() })
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun desktopListSeparatesTheViewingButtonFromTheDrawerAndShowsActualDifferences() {
        val folder = Files.createTempDirectory("momently-list-action")
        val library = openMediaLibrary(folder.resolve("library.db"))
        try {
            val id = runBlocking {
                val profile = ServerProfile("local", ServerKind.JELLYFIN, "Home", "https://media.invalid", "host", "user", "reader")
                val remote = RemoteItem("remote", MediaKind.MOVIE, "Lake", played = false)
                val store = library.servers
                store.save(profile)
                val match = store.preview(profile.id, listOf(remote)).single()
                store.apply(profile.id, "movies", listOf(ImportChoice(remote, null, match)))
                store.bindings(profile.id).single().ref.id
            }
            runComposeUiTest {
                setContent { App(library, NoDocuments) }
                await("movieList").performClick()
                await("movieListWatch-$id").requestFocus().performKeyInput { pressKey(Key.Enter) }
                onNodeWithTag("movieDetails").assertDoesNotExist()
                await("watchNote").performTextInput("Sunset")
                await("save").performScrollTo().performClick()
                waitUntil(conditionDescription = "Server snapshot differs from saved film", timeoutMillis = 10_000) {
                    onAllNodesWithTag("movieDifference-$id", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                }
                onNodeWithTag("movieDetails").assertDoesNotExist()
                await("movieCard").performClick()
                // Compose the records panel first. Its server row arrives asynchronously from SQLite.
                await("movieDetails").performScrollToKey("panel")
                await("sourceReview-local").performScrollTo().assertIsDisplayed().assertIsEnabled()
            }
            assertEquals("Sunset", runBlocking { library.movies.entries.first().single().watches.single().note })
            assertEquals(false, runBlocking { library.servers.bindings("local").single().played })
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }
}
