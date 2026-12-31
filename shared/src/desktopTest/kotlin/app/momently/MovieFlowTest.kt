package app.momently

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.momently.data.openMediaLibrary
import app.momently.media.WatchDraft
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlin.time.Clock

@OptIn(ExperimentalTestApi::class)
class MovieFlowTest {
    @Test
    fun compactHistoryExpandsBeyondThreeAndEditsAnUndatedViewing() {
        val folder = Files.createTempDirectory("momently-film-history")
        val library = openMediaLibrary(folder.resolve("journal.db"))
        try {
            val unknown = runBlocking {
                val movie = library.movies.addMovie("Seasons", null, null, WatchDraft(null, "Archive"))
                for (day in 1..3) library.movies.addWatch(movie, WatchDraft(LocalDate(2025, 1, day)))
                library.movies.entries.first().single().watches.single { it.date == null }.id
            }
            runComposeUiTest {
                setContent { Box(Modifier.width(390.dp)) { App(library, NoDocuments) } }
                fun node(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                node("movieCard").performClick()
                node("movieHistory").assertTextContains("4", substring = true)
                node("movieRecords").assertIsSelected()
                onNodeWithTag("movieNewWatch").assertDoesNotExist()
                node("logWatch").assertIsDisplayed()
                node("editWatch").assertExists()
                onNodeWithTag("movieWatch-$unknown").assertDoesNotExist()
                node("movieMoreHistory").performScrollTo().performClick()
                node("editWatch-$unknown").performScrollTo().performClick()
                node("watchNote").assertTextContains("Archive")
                onNodeWithTag("watchDate").assertDoesNotExist()
                node("watchUnknownDate").performClick()
                node("watchDate").performTextReplacement("2025-01-01")
                node("save").performScrollTo().performClick()
                node("draftQuestion").assertExists()
                node("draftConfirm").performClick()
                waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("draftQuestion").fetchSemanticsNodes().isEmpty() }
                node("movieHistory").assertTextContains("4", substring = true)
            }
            val watches = runBlocking { library.movies.entries.first().single().watches }
            assertEquals(4, watches.size)
            assertEquals(LocalDate(2025, 1, 1), watches.single { it.id == unknown }.date)
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }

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
                    onNodeWithTag("movieWatched").performScrollTo().performClick()
                    onNodeWithTag("watchDate").assertDoesNotExist()
                    saveAndClose()

                    awaitNode(hasTestTag("logWatch"))
                    onNodeWithTag("movieRecords").assertIsSelected()
                    onNodeWithTag("movieHistory").assertTextContains("0", substring = true)
                    onNodeWithTag("movieProfile").performScrollTo().performClick()
                    onNodeWithTag("movieSeen").assertIsSelected()
                    onNodeWithTag("movieRecords").performScrollTo().performClick()
                    val saved = runBlocking { library.movies.entries.first() }.single()
                    assertEquals(true, saved.seenWithoutHistory)
                    assertEquals(0, saved.watches.size)
                    onNodeWithTag("logWatch").performClick()
                    onNodeWithTag("watchDate").assertTextContains(Clock.System.todayIn(TimeZone.currentSystemDefault()).toString())
                        .performTextReplacement("2025-03-10")
                    onNodeWithTag("watchNote").performTextInput("Friday show")
                    saveAndClose()

                    awaitNode(hasTestTag("editWatch"))
                    onNodeWithTag("editWatch").performScrollTo().performClick()
                    onNodeWithTag("watchNote").assertTextContains("Friday show")
                    onNodeWithTag("watchDate").performTextReplacement("2025-03-14")
                    saveAndClose()

                    awaitNode(hasText("2025-03-14", substring = true) and !hasSetTextAction())
                    onNodeWithTag("movieHistory").assertTextContains("1", substring = true)
                    onNodeWithTag("movieCredits").performScrollTo().performClick().assertIsSelected()
                    onNodeWithTag("editWatch").assertDoesNotExist()
                    onNodeWithTag("movieProfile").performScrollTo().performClick().assertIsSelected()
                    onNodeWithTag("editRating").performScrollTo().performClick()
                    awaitNode(hasTestTag("movieRating"))
                    onNodeWithTag("movieRating").performTextInput("8.5")
                    saveAndClose()
                    awaitNode(hasTestTag("movieProfileRating") and hasText("8.5 / 10"))
                    onNodeWithTag("movieRecords").performScrollTo().performClick()
                    onNodeWithTag("editWatch").assertExists()
                    onNodeWithTag("logWatch").performClick()
                    onNodeWithTag("watchDate").performTextReplacement("2025-03-14")
                    onNodeWithTag("save").performScrollTo().performClick()
                    onNodeWithTag("draftKeepEditing").assertIsFocused().performClick()
                    onNodeWithTag("watchDate").assertTextContains("2025-03-14")
                    onNodeWithTag("cancelEntry").performScrollTo().performClick()
                    onNodeWithTag("draftConfirm").performClick()
                    onNodeWithTag("movieHistory").assertTextContains("1", substring = true)
                }
            } finally {
                library.close()
            }

            val reopened = openMediaLibrary(db)
            try {
                val film = runBlocking { reopened.movies.entries.first() }.single()
                assertEquals("Northern Light", film.title)
                assertEquals(17, film.rating)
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
