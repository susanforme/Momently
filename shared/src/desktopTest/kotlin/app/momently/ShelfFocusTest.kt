package app.momently

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import java.util.Locale
import kotlin.test.Test
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class ShelfFocusTest {
    private fun ComposeUiTest.await(tag: String): SemanticsNodeInteraction {
        waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
            onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
        return onNodeWithTag(tag)
    }

    @Test
    fun escapeReturnsToTheOpenedGameAndToSearchWhenAMovieNoLongerMatches() {
        val dir = Files.createTempDirectory("momently-focus")
        val library = openMediaLibrary(dir.resolve("library.db"))
        try {
            val game = runBlocking {
                val movie = library.movies.addMovie("Night", 2019, 14, null)
                library.movies.setFavorite(movie, true)
                library.games.saveGame(null, GameDraft("First"))
                library.games.saveGame(null, GameDraft("Second"))
            }
            runComposeUiTest {
                setContent { App(library, NoDocuments) }
                await("movieCard").requestFocus().performKeyInput { pressKey(Key.Enter) }
                await("movieBack").assertIsFocused().performKeyInput { pressKey(Key.Escape) }
                await("movieCard").assertIsFocused()

                await("searchFilter").performClick()
                await("filterFavorites").performScrollTo().performClick()
                await("movieCard").performClick()
                await("movieMore").performClick()
                await("favorite").performClick()
                await("movieFilteredOut")
                await("movieBack").requestFocus().performKeyInput { pressKey(Key.Escape) }
                await("search").assertIsFocused()
                onNodeWithTag("movieCard").assertDoesNotExist()

                await("categoryGames").performClick()
                await("entryList").performClick()
                await("entry-$game").requestFocus().performKeyInput { pressKey(Key.Enter) }
                await("entryBack").assertIsFocused().performKeyInput { pressKey(Key.Escape) }
                await("entry-$game").assertIsFocused()
            }
        } finally {
            library.close()
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun narrowLargeTextGivesBilingualTitlesTheirOwnLineOnGridAndInDetails() {
        val dir = Files.createTempDirectory("momently-title")
        val library = openMediaLibrary(dir.resolve("library.db"))
        val previous = Locale.getDefault()
        val movie = Movie("local", "花样年华 In the Mood for Love", 2000, 20, emptyList())
        try {
            for (language in listOf("en", "zh")) {
                runComposeUiTest {
                    setContent {
                        ProvideAppLanguage(language) {
                            WithMetadata(library.enrichment, NoDocuments) {
                                CompositionLocalProvider(
                                    LocalShellCompact provides true,
                                    LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f),
                                ) {
                                    Box(Modifier.width(320.dp)) { MovieShelf(library.movies, listOf(movie), null) }
                                }
                            }
                        }
                    }
                    onNodeWithTag("moviePosterTitle", useUnmergedTree = true)
                        .assertTextEquals(movie.title).assertWidthIsAtLeast(120.dp)
                    onNodeWithTag("movieCard").performSemanticsAction(SemanticsActions.OnClick)
                    await("movieHeading").assertTextEquals(movie.title).assertWidthIsAtLeast(220.dp)
                    onNodeWithTag("movieDetails").performScrollToKey("tabs")
                    await("movieProfile").performScrollTo().performClick()
                    onNodeWithTag("movieDetails").performScrollToKey("panel")
                    await("movieMore").performScrollTo().assertIsDisplayed()
                    onNodeWithTag("movieBack").assertIsDisplayed()
                }
            }
        } finally {
            Locale.setDefault(previous)
            library.close()
            dir.toFile().deleteRecursively()
        }
    }
}
