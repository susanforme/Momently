package app.momently

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

@OptIn(ExperimentalTestApi::class)
class ShelfBrowsingTest {
    private fun ComposeUiTest.await(tag: String): SemanticsNodeInteraction {
        waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
            onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
        return onNodeWithTag(tag)
    }

    private fun ComposeUiTest.choose(trigger: String, item: String) {
        await(trigger).performClick()
        await(item).performScrollTo().performClick()
        waitForIdle()
    }

    @Test
    fun compactGameFiltersCombineAndChangingOnlyTheStatusPreservesFavorites() {
        val dir = Files.createTempDirectory("momently-compact-browse")
        val library = openMediaLibrary(dir.resolve("library.db"))
        try {
            val (paused, playing, other) = runBlocking {
                val paused = library.games.saveGame(null, GameDraft("First", status = GameStatus.PAUSED, favorite = true))
                val playing = library.games.saveGame(null, GameDraft("Second", status = GameStatus.PLAYING, favorite = true))
                val other = library.games.saveGame(null, GameDraft("Third", status = GameStatus.PLAYING))
                library.games.logSession(playing, LocalDate(2024, 9, 3), 40, "Summer trip")
                Triple(paused, playing, other)
            }
            runComposeUiTest {
                setContent { Box(Modifier.width(320.dp)) { App(library, NoDocuments) } }
                await("categoryGames").performClick()
                await("entryList").performClick()
                await("entrySearchSort").assertIsDisplayed()
                choose("entrySearchFilter", "entryFilter3")
                choose("entrySearchFilter", "entryFilter7")
                await("entry-$paused").assertIsDisplayed()
                onNodeWithTag("entry-$playing").assertDoesNotExist()
                choose("entrySearchFilter", "entryFilter1")
                await("entry-$playing").assertIsDisplayed()
                onNodeWithTag("entry-$paused").assertDoesNotExist()
                onNodeWithTag("entry-$other").assertDoesNotExist()
                await("categoryGames").requestFocus().performKeyInput {
                    keyDown(Key.CtrlLeft)
                    pressKey(Key.F)
                    keyUp(Key.CtrlLeft)
                }
                await("entrySearch").assertIsFocused().performTextInput("summer")
                await("entry-$playing").performClick()
                await("entryBack").performClick()
                await("categoryMovies").performClick()
                await("addMovie")
                await("categoryGames").performClick()
                await("entrySearch").assertTextContains("summer")
                await("entryFilter3").assertIsSelected()
                await("entryFilter1").assertIsSelected()
                await("entrySearchClear").performClick()
                await("entrySearch").assertIsFocused()
                await("entrySearchClose").performClick()
                onNodeWithTag("entrySearch").assertDoesNotExist()
                choose("entrySearchFilter", "entryFilter0")
                await("entry-$other").assertExists()
            }
        } finally {
            library.close()
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun desktopShortcutFromRailSearchesLocalCreditsAndBothRatingOrdersPutUnratedLast() {
        val dir = Files.createTempDirectory("momently-rail-browse")
        val library = openMediaLibrary(dir.resolve("library.db"))
        try {
            runBlocking {
                library.movies.addMovie("Lake", 2008, 0, null, details = MovieInfo(originalTitle = "Am See"))
                library.movies.addMovie("Sea", 2020, 17, WatchDraft(null, "June trip"), details = MovieInfo(directors = "Ali"))
                library.movies.addMovie("Sky", 2024, null, null)
            }
            runComposeUiTest {
                setContent { App(library, NoDocuments) }
                val field = await("search")
                await("categoryMovies").requestFocus().performKeyInput {
                    keyDown(Key.CtrlLeft)
                    pressKey(Key.F)
                    keyUp(Key.CtrlLeft)
                }
                field.assertIsFocused()
                for ((term, title) in listOf("am see" to "Lake", "ali" to "Sea", "June" to "Sea", "2024" to "Sky")) {
                    field.performTextReplacement(term)
                    onNodeWithTag("movieCard").assertTextContains(title)
                }
                field.performTextClearance()
                choose("searchSort", "searchOrder3")
                onAllNodesWithTag("movieCard")[0].assertTextContains("Sea")
                onAllNodesWithTag("movieCard")[2].assertTextContains("Sky")
                choose("searchSort", "searchOrder4")
                onAllNodesWithTag("movieCard")[0].assertTextContains("Lake")
                onAllNodesWithTag("movieCard")[2].assertTextContains("Sky")
                choose("searchFilter", "filterRated")
                onAllNodesWithTag("movieCard").assertCountEquals(2)
                choose("searchFilter", "filterUnrated")
                onNodeWithTag("movieCard").assertTextContains("Sky")
            }
        } finally {
            library.close()
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun narrowLargeTextNavigationKeepsEveryCategoryReachable() = runComposeUiTest {
        var selected = MediaKind.MOVIE
        setContent {
            MomentlyTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                    Box(Modifier.width(320.dp)) { CategoryStrip(MediaKind.MOVIE) { selected = it } }
                }
            }
        }
        for (tag in listOf("categoryGames", "categoryMovies", "categorySeries", "categoryMusic")) {
            onNodeWithTag(tag).assertIsDisplayed().assertHeightIsAtLeast(44.dp)
        }
        onNodeWithTag("categoryMusic").performClick()
        runOnIdle { assertEquals(MediaKind.MUSIC, selected) }
    }
}
