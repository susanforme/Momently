package app.momently

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.momently.data.openMediaLibrary
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class CanvasNavigationTest {
    private fun ComposeUiTest.await(tag: String): SemanticsNodeInteraction {
        waitUntil(conditionDescription = tag, timeoutMillis = 10000) {
            onAllNodesWithTag(tag).fetchSemanticsNodes().size == 1
        }
        return onNodeWithTag(tag)
    }

    @Test fun compactBarHasStatsAndKeepsSearchOnTheCurrentPage() = withJournal { library ->
        runComposeUiTest {
            setContent { Box(Modifier.width(390.dp)) { App(library, NoDocuments) } }
            await("libraryModules").assertIsSelected().onParent().onChildren().assertCountEquals(4)
            await("librarySettings").assertIsDisplayed()
            onNodeWithTag("libraryRecords").assertDoesNotExist()
            await("libraryStats").performClick().assertIsSelected()
            await("statsDashboard").assertIsDisplayed()
            onNodeWithTag("overviewBack").assertDoesNotExist()
            await("librarySearch").performClick()
            await("libraryQuery").performTextInput("Cloud")
            await("searchCount")
            await("shellBack").performClick()
            await("libraryStats").assertIsSelected()
            await("overviewHero").assertIsDisplayed()
            await("librarySettings").performClick()
            await("librarySearch").performClick()
            await("libraryQuery").assertTextContains("Cloud")
        }
    }

    @Test fun windowSearchKeepsItsInsetsWhileEditingAndAlignsResults() = withJournal { library ->
        runComposeUiTest {
            setContent { App(library, NoDocuments) }
            fun checkField(open: Boolean) {
                val bar = await("windowHeader").fetchSemanticsNode().boundsInRoot
                val field = await("librarySearch").fetchSemanticsNode().boundsInRoot
                assertEquals(48f, bar.height)
                assertEquals(32f, field.height)
                assertEquals(if (open) 576f else 448f, field.width)
                assertEquals(8f, field.top - bar.top)
                assertEquals(8f, bar.bottom - field.bottom)
                assertEquals(bar.center.x, field.center.x)
                if (open) {
                    val layer = await("searchLayer").fetchSemanticsNode().boundsInRoot
                    assertEquals(field.left, layer.left)
                    assertEquals(field.right, layer.right)
                    assertEquals(9f, layer.top - field.bottom) // Includes the divider.
                }
            }
            checkField(false)
            await("librarySearch").performClick()
            checkField(true)
            await("libraryQuery").performTextInput("Cloud")
            checkField(true)
            await("clearQuery").performClick()
            checkField(true)
            await("shellBack").performClick()
            checkField(false)
        }
    }

    @Test fun resultsShrinkWithTheFieldBesideNativeMacControls() = withJournal { library ->
        val mac = DesktopWindowControls(DesktopPlatform.Mac, false, {}, {}, {}) {}
        runComposeUiTest {
            setContent {
                CompositionLocalProvider(LocalDesktopWindow provides mac) {
                    Box(Modifier.width(840.dp)) { App(library, NoDocuments) }
                }
            }
            await("librarySearch").performClick()
            await("libraryQuery").performTextInput("Cloud")
            val field = await("librarySearch").fetchSemanticsNode().boundsInRoot
            val layer = await("searchLayer").fetchSemanticsNode().boundsInRoot
            assertEquals(416f, field.width)
            assertEquals(field.left, layer.left)
            assertEquals(field.right, layer.right)
            onNodeWithTag("windowClose").assertDoesNotExist()
        }
    }

    @Test fun desktopGameAndMoviePagesKeepTheRailVisible() = withJournal { library ->
        val game = runBlocking { library.games.saveGame(null, app.momently.media.GameDraft("Meadow")) }
        runComposeUiTest {
            setContent { App(library, NoDocuments) }
            await("categoryGames").performClick()
            await("entry-$game").performClick()
            await("gameDetails").assertIsDisplayed()
            await("categoryGames").assertIsSelected().performClick()
            onNodeWithTag("gameDetails").assertDoesNotExist()
            await("entry-$game").performClick()
            await("gameDetails")
            await("categoryMovies").performClick()
            await("movieCard").performClick()
            await("movieBack")
            await("categoryMovies").assertIsDisplayed().assertIsSelected()
            await("categoryGames").assertIsDisplayed()
            await("movieBack").performClick()
            await("categoryGames").performClick()
            await("entry-$game").assertIsDisplayed()
            onNodeWithTag("gameDetails").assertDoesNotExist()
        }
    }

    @Test fun desktopFindReturnsToTheLocalField() = withJournal { library ->
        runComposeUiTest {
            setContent { App(library, NoDocuments) }
            await("search")
            await("librarySearch").performClick()
            await("libraryQuery").performTextInput("Cloud")
            await("searchCount")
            await("indexShortcuts").assertIsDisplayed()
            await("libraryQuery").performKeyInput { keyDown(Key.CtrlLeft); pressKey(Key.F); keyUp(Key.CtrlLeft) }
            waitUntil(timeoutMillis = 10000) { onAllNodesWithTag("searchLayer").fetchSemanticsNodes().isEmpty() }
            await("search").assertIsFocused()
        }
    }

    @Test fun downMovesTheInitialDesktopHighlightToTheNextHit() = withJournal { library ->
        runBlocking { library.movies.addMovie("Cloud Atlas", 2012, null, null) }
        runComposeUiTest {
            setContent { App(library, NoDocuments) }
            await("librarySearch").performClick()
            await("libraryQuery").performTextInput("Cloud")
            await("searchCount")
            val rows = onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag("searchResults")))
            rows[0].assertIsSelected()
            await("libraryQuery").performKeyInput { pressKey(Key.DirectionDown) }
            rows[1].assertIsSelected()
        }
    }

    private fun withJournal(test: (app.momently.media.MediaLibrary) -> Unit) {
        val root = Files.createTempDirectory("canvas-navigation")
        val library = openMediaLibrary(root.resolve("test.db"))
        try {
            runBlocking { library.movies.addMovie("Cloud", 2022, null, null) }
            test(library)
        } finally {
            library.close()
            root.toFile().deleteRecursively()
        }
    }
}
