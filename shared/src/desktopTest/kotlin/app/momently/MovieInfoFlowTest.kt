package app.momently

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.momently.data.openMediaLibrary
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

@OptIn(ExperimentalTestApi::class)
class MovieInfoFlowTest {
    @Test
    fun compactEditorRejectsPremiereConflictsAndUpdatesTheReviewWithoutCreatingAViewing() {
        val folder = Files.createTempDirectory("momently-film-details")
        val library = openMediaLibrary(folder.resolve("library.db"))
        try {
            runComposeUiTest {
                setContent { Box(Modifier.width(390.dp)) { App(library, NoDocuments) } }
                fun await(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                fun enter(tag: String, text: String) {
                    await(tag).performScrollTo().performTextReplacement(text)
                }
                fun save() {
                    await("save").assertIsEnabled().performScrollTo().performClick()
                    waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("save").fetchSemanticsNodes().isEmpty() }
                }
                await("addMovie").performClick()
                await("addManual").performClick()
                enter("movieTitle", "Crossing")
                enter("movieYear", "2022")
                await("movieInfoToggle").performScrollTo().performClick()
                enter("moviePremiere", "2023-02-29")
                onNodeWithTag("save").assertIsNotEnabled()
                enter("moviePremiere", "2024-02-29")
                onNodeWithTag("save").assertIsNotEnabled()
                enter("movieYear", "")
                enter("movieOriginalTitle", "Winter Crossing")
                enter("movieGenres", "Drama")
                enter("movieDirectors", "Lea")
                enter("movieCast", "Kai")
                enter("movieSynopsis", "A crossing in winter.")
                enter("movieReview", "First impression")
                save()
                await("movieRecords").assertIsSelected()
                await("movieProfile").performScrollTo().performClick().assertIsSelected()
                await("filmReview").assertTextContains("First impression")
                await("editShortReview").performScrollTo().performClick()
                enter("shortReview", "Updated from profile")
                await("saveShortReview").performClick()
                waitUntil(timeoutMillis = 10_000) {
                    onAllNodes(hasTestTag("filmReview") and hasText("Updated from profile")).fetchSemanticsNodes().isNotEmpty()
                }
                await("movieMore").performScrollTo().performClick()
                await("editMovie").performClick()
                await("movieYear").assertTextContains("2024")
                await("movieInfoToggle").performScrollTo().performClick()
                await("moviePremiere").assertTextContains("2024-02-29")
                enter("movieReview", "Revised review")
                save()
                waitUntil(timeoutMillis = 10_000) {
                    onAllNodes(hasTestTag("filmReview") and hasText("Revised review")).fetchSemanticsNodes().isNotEmpty()
                }
                onNodeWithTag("movieDetails").performScrollToKey("summary")
                onNodeWithTag("filmSynopsis").assertTextContains("A crossing in winter.")
            }
            val film = runBlocking { library.movies.entries.first().single() }
            assertEquals(LocalDate(2024, 2, 29), film.details.premiereDate)
            assertEquals("Revised review", film.details.review)
            assertTrue(film.watches.isEmpty())
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }
}
