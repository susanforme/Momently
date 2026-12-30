package app.momently

import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.data.openMediaLibrary
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

@OptIn(ExperimentalTestApi::class)
class MovieFlowTest {
    @Test
    fun addViewCorrectAndRate() {
        val folder = Files.createTempDirectory("momently-flow")
        val db = folder.resolve("journal.db")
        try {
            val library = openMediaLibrary(db)
            try {
                runComposeUiTest {
                    setContent { App(library, NoDocuments) }

                    fun awaitNode(matcher: SemanticsMatcher) {
                        waitUntil(timeoutMillis = 10_000) {
                            onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
                        }
                    }

                    fun saveAndClose() {
                        onNodeWithTag("save").performClick()
                        // The database flow can emit before the editor's save callback dismisses the dialog.
                        waitUntil(conditionDescription = "Movie editor closed", timeoutMillis = 10_000) {
                            onAllNodesWithTag("save").fetchSemanticsNodes().isEmpty()
                        }
                    }

                    awaitNode(hasTestTag("addMovie"))
                    onNodeWithTag("addMovie").performClick()
                    onNodeWithTag("addManual").performClick()
                    onNodeWithTag("movieTitle").performTextInput("Northern Light")
                    saveAndClose()

                    awaitNode(hasTestTag("logWatch"))
                    onNodeWithTag("logWatch").performClick()
                    onNodeWithTag("watchDate").performTextReplacement("2025-03-10")
                    onNodeWithTag("watchNote").performTextInput("Friday show")
                    saveAndClose()

                    awaitNode(hasTestTag("editWatch"))
                    onNodeWithTag("editWatch").performClick()
                    onNodeWithTag("watchNote").assertTextContains("Friday show")
                    onNodeWithTag("watchDate").performTextReplacement("2025-03-14")
                    saveAndClose()

                    onNodeWithTag("movieHistory").performScrollTo().performClick()
                    awaitNode(hasText("2025-03-14", substring = true) and !hasSetTextAction())
                    onNodeWithTag("movieHistory").performClick()
                    onNodeWithTag("editRating").performClick()
                    awaitNode(hasTestTag("movieRating"))
                    onNodeWithTag("movieRating").performTextInput("8.5")
                    saveAndClose()
                    awaitNode(hasText("8.5 / 10"))

                    onNodeWithTag("movieResume").performScrollTo().performClick()
                    onNodeWithTag("resumeMinutes").performTextReplacement("12")
                    onNodeWithTag("resumeSeconds").performTextReplacement("60")
                    onNodeWithTag("saveResume").assertIsNotEnabled()
                    onNodeWithTag("resumeSeconds").performTextReplacement("59")
                    onNodeWithTag("saveResume").assertIsEnabled().performClick()
                    awaitNode(hasTestTag("movieResume") and hasText("12:59", substring = true))
                }
            } finally {
                library.close()
            }

            val reopened = openMediaLibrary(db)
            try {
                val film = runBlocking { reopened.movies.entries.first() }.single()
                assertEquals("Northern Light", film.title)
                assertEquals(17, film.rating)
                assertEquals((12 * 60 + 59) * 10_000_000L, film.positionTicks)
                assertEquals(LocalDate(2025, 3, 14), film.watches.single().date)
                assertEquals("Friday show", film.watches.single().note)
            } finally {
                reopened.close()
            }
        } finally {
            folder.toFile().deleteRecursively()
        }
    }
}
