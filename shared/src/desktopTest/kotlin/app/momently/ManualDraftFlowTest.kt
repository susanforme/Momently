package app.momently

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.momently.data.openMediaLibrary
import app.momently.media.GameDraft
import app.momently.media.MediaKind
import app.momently.media.MediaRef
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class ManualDraftFlowTest {
    private fun ComposeUiTest.await(tag: String): SemanticsNodeInteraction {
        waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
            onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
        return onNodeWithTag(tag)
    }

    private fun ComposeUiTest.click(tag: String) = await(tag).performScrollTo().performClick()

    @Test
    fun compactMovieEditorAndPositionBothDefaultToKeepingTheDraft() {
        val dir = Files.createTempDirectory("momently-keep-draft")
        val library = openMediaLibrary(dir.resolve("library.db"))
        try {
            runComposeUiTest {
                setContent { Box(Modifier.width(360.dp)) { App(library, NoDocuments) } }
                await("addMovie").performClick()
                await("addManual").performClick()
                await("movieTitle").performTextInput("North")
                click("cancelEntry")
                await("draftKeepEditing").assertIsFocused().performKeyInput { pressKey(Key.Escape) }
                await("movieTitle").assertTextContains("North")
                click("save")
                await("movieDetails").performScrollToNode(hasTestTag("movieResume"))
                // The asynchronously loaded metadata above this row can move its hit area.
                await("movieResume").performScrollTo().assertIsEnabled()
                    .performSemanticsAction(SemanticsActions.OnClick)
                await("resumeMinutes").performTextReplacement("37")
                click("cancelEntry")
                await("draftKeepEditing").assertIsFocused().performClick()
                await("resumeMinutes").assertTextContains("37")
                click("cancelEntry")
                click("draftConfirm")
                onNodeWithTag("resumeMinutes").assertDoesNotExist()
                await("movieDetails").performScrollToNode(hasTestTag("movieBack"))
                await("movieBack").performClick()
                await("movieCard").performClick()
                await("movieDetails").performScrollToNode(hasTestTag("movieResume"))
                await("movieResume").assertTextContains("0:00", substring = true)
            }
            val movie = runBlocking { library.movies.entries.first().single() }
            assertEquals("North", movie.title)
            assertEquals(0L, movie.positionTicks)
        } finally {
            library.close()
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun localCreationOpensOnlyItsOwnEntryAndChangesToTheFirstRowNeverNavigate() {
        val dir = Files.createTempDirectory("momently-open-created")
        val library = openMediaLibrary(dir.resolve("library.db"))
        try {
            val old = runBlocking { library.games.saveGame(null, GameDraft("Old")) }
            runComposeUiTest {
                setContent { App(library, NoDocuments) }
                await("categoryGames").performClick()
                await("entry-$old")
                await("addEntry").performClick()
                await("addManual").performClick()
                await("gameTitle").performTextInput("New")
                click("cancelEntry")
                await("draftKeepEditing").assertIsFocused().performClick()
                await("gameTitle").assertTextContains("New")
                click("saveEntry")
                await("gameLog")
                click("gameEdit")
                await("gameTitle").assertTextContains("New")
                click("cancelEntry")
                await("entryBack").performClick()
                val id = runBlocking { library.games.games.first().single { it.details.title == "New" }.id }
                val ref = MediaRef(MediaKind.GAME, id)
                await("entry-$id")
                runBlocking { library.management.trash(setOf(ref)) }
                waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("entry-$id").fetchSemanticsNodes().isEmpty() }
                await("entry-$old").assertIsDisplayed()
                onNodeWithTag("entryBack").assertDoesNotExist()
                runBlocking { library.management.restore(setOf(ref)) }
                await("entry-$id").assertIsDisplayed()
                onNodeWithTag("entryBack").assertDoesNotExist()
            }
        } finally {
            library.close()
            dir.toFile().deleteRecursively()
        }
    }
}
