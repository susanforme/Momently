package app.momently

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.momently.data.openMediaLibrary
import app.momently.media.SearchHistory
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class SearchHistoryUiTest {
    @Test
    fun privateByDefaultThenConfirmOpenSuggestForgetClearAndRevoke() {
        val dir = Files.createTempDirectory("momently-history-ui")
        val library = openMediaLibrary(dir.resolve("library.db"))
        try {
            val movie = runBlocking { library.movies.addMovie("Moonrise", null, null, null) }
            fun state() = runBlocking { library.searchHistory.history.first() }
            runComposeUiTest {
                setContent { Box(Modifier.width(390.dp)) { App(library, NoDocuments) } }
                fun await(tag: String, match: SemanticsMatcher = isEnabled()): SemanticsNodeInteraction {
                    val target = hasTestTag(tag) and match
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodes(target).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNode(target)
                }
                fun click(tag: String) = await(tag).performClick()
                fun replace(value: String) = await("libraryQuery").performTextReplacement(value)
                fun confirm(value: String) {
                    replace(value)
                    click("confirmSearch")
                    waitUntil(conditionDescription = "recorded", timeoutMillis = 10_000) {
                        state().terms.firstOrNull() == value
                    }
                }
                click("librarySearch")
                replace("moon")
                await("hit-$movie").assertIsDisplayed()
                onNodeWithTag("confirmSearch").assertDoesNotExist()
                click("searchHistory")
                await("searchHistoryToggle").assertIsOff().performClick()
                await("searchHistoryToggle", isOn())
                click("searchHistoryClose")
                assertEquals(SearchHistory(true, emptyList()), state())
                confirm("Sunset")
                replace("moon")
                click("hit-$movie")
                await("movieBack").performClick()
                assertEquals(listOf("moon", "Sunset"), state().terms)
                click("librarySearch")
                replace("SET")
                click("searchHistory")
                await("suggestion-0", hasText("Sunset")).performScrollTo().performClick()
                await("libraryQuery").assertTextContains("Sunset")
                assertEquals(listOf("moon", "Sunset"), state().terms)
                click("clearQuery")
                click("searchHistory")
                await("forgetSuggestion-0").performScrollTo().performClick()
                await("suggestion-0", hasText("Sunset"))
                assertEquals(listOf("Sunset"), state().terms)
                click("searchHistoryClear")
                click("searchHistoryCancel")
                click("searchHistoryClear")
                click("searchHistoryPurge")
                waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("suggestion-0").fetchSemanticsNodes().isEmpty() }
                click("searchHistoryClose")
                assertEquals(SearchHistory(true, emptyList()), state())
                confirm("Final")
                click("searchHistory")
                click("searchHistoryToggle")
                click("searchHistoryPurge")
                await("searchHistoryToggle", isOff())
                click("searchHistoryClose")
                assertEquals(SearchHistory(false, emptyList()), state())
            }
        } finally {
            library.close()
            dir.toFile().deleteRecursively()
        }
    }
}
