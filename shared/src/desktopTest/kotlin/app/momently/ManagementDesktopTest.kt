package app.momently

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.data.openMediaLibrary
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class ManagementDesktopTest {
    @Test
    fun rangeSelectionAndContextActionsRespectFilterFocusAndConfirmation() {
        val folder = Files.createTempDirectory("momently-desktop-selection")
        val library = openMediaLibrary(folder.resolve("media.db"))
        try {
            val ids = runBlocking {
                listOf("River A", "River B", "River C", "Sea").map {
                    library.movies.addMovie(it, null, null, null)
                }
            }
            fun favorites() = runBlocking {
                library.management.entries.first().filter { it.favorite }.map { it.ref.id }.toSet()
            }
            var exits = 0
            runComposeUiTest {
                val controls = DesktopWindowControls(DesktopPlatform.Linux, false, {}, {}, {}) {}
                setContent {
                    CompositionLocalProvider(LocalDesktopWindow provides controls) {
                        MomentlyTheme { ManagementScreen(library.management, null) { exits++ } }
                    }
                }
                fun await(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                await("manageBack").assertIsFocused()
                val trash = await("manageTrash").assertIsNotSelected()
                trash.performMouseInput { moveTo(center) }
                trash.assertIsNotSelected()
                await("manageLibrary").assertIsSelected()
                trash.performMouseInput { click() }
                trash.assertIsSelected()
                await("manageLibrary").performClick().assertIsSelected()
                fun row(i: Int) = await("manage-" + ids[i])
                fun SemanticsNodeInteraction.chord(modifier: Key, key: Key) = performKeyInput {
                    keyDown(modifier)
                    pressKey(key)
                    keyUp(modifier)
                }

                val query = await("manageQuery")
                query.performTextInput("River")
                query.chord(Key.CtrlLeft, Key.A)
                onNodeWithTag("manageMove").assertDoesNotExist()
                row(0).performMouseInput { click() }
                row(0).assertIsOn()
                row(2).requestFocus().chord(Key.ShiftLeft, Key.Spacebar)
                for (i in 0..2) row(i).assertIsOn()
                row(2).performKeyInput { pressKey(Key.Escape) }
                assertEquals(0, exits)
                for (i in 0..2) row(i).assertIsOff()
                row(2).chord(Key.CtrlLeft, Key.A)
                for (i in 0..2) row(i).assertIsOn()
                row(2).chord(Key.MetaLeft, Key.A)
                for (i in 0..2) row(i).assertIsOn()

                row(1).performMouseInput { rightClick() }
                await("manageContextFavorite").performClick()
                await("manageCancel").performClick()
                assertTrue(favorites().isEmpty())
                row(1).assertIsOn()
                row(1).performMouseInput { rightClick() }
                await("manageContextFavorite").performClick()
                await("manageConfirm").performClick()
                await("manageDone")
                assertEquals(ids.take(3).toSet(), favorites())

                query.performTextClearance()
                row(0).performClick()
                row(3).performScrollTo().performMouseInput { rightClick() }
                await("manageContextFavorite").performClick()
                await("manageCancel").performClick()
                row(3).assertIsOff()
                row(0).performScrollTo().assertIsOn()
                assertEquals(ids.take(3).toSet(), favorites())
            }
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }
}
