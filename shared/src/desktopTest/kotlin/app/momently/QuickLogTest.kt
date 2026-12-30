package app.momently

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

@OptIn(ExperimentalTestApi::class)
class QuickLogTest {
    @Test
    fun logFromCompactTimelineThenEditOnlyThatViewingAndFilterByKind() {
        val folder = Files.createTempDirectory("momently-log")
        val library = openMediaLibrary(folder.resolve("log.db"))
        try {
            val id = runBlocking {
                val game = library.games.saveGame(null, GameDraft("North"))
                library.games.logSession(game, LocalDate(2020, 2, 3), 12)
                library.movies.addMovie("North", 2020, 0, WatchDraft(LocalDate(2020, 1, 1), "First"))
            }
            runComposeUiTest {
                setContent { Box(Modifier.width(390.dp)) { App(library, NoDocuments) } }
                fun await(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                await("libraryRecords").performClick()
                await("logFilter-MOVIE").performClick()
                await("logNew").performClick()
                await("logQuery").performTextInput("North")
                await("logTitle-$id").performClick()
                await("watchNote").performScrollTo().performTextInput("Again")
                await("save").performScrollTo().performClick()
                waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("save").fetchSemanticsNodes().isEmpty() }
                val event = runBlocking { library.movies.entries.first().single().watches.single { it.note == "Again" } }
                await("editActivity-" + event.id).performClick()
                await("watchNote").performScrollTo().performTextReplacement("Second")
                await("save").performScrollTo().performClick()
                // The editor contains the same text until its window closes. Wait for the row.
                waitUntil(conditionDescription = "updated viewing in timeline", timeoutMillis = 10_000) {
                    onAllNodesWithTag("save").fetchSemanticsNodes().isEmpty() &&
                        onAllNodesWithText("Second").fetchSemanticsNodes().isNotEmpty()
                }
                await("logFilter-MOVIE").assertIsOn()
                onNodeWithTag("logDay-2020-02-03").assertDoesNotExist()
                await("logFilter-GAME").performScrollTo().performClick()
                await("logFilter-GAME").assertIsOn()
                await("logDay-2020-02-03").assertIsDisplayed()
                onNodeWithTag("activity-film-" + event.id).assertDoesNotExist()
            }
            assertEquals(listOf("First", "Second"), runBlocking {
                library.movies.entries.first().single().watches.map { it.note }.sorted()
            })
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }
}
