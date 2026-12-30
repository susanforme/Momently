package app.momently

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.Test
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class InlineSearchTest {
    @Test
    fun keyboardSearchFromSeriesRestoresDetailAndQuery() {
        val folder = Files.createTempDirectory("inline-search")
        val library = openMediaLibrary(folder.resolve("journal.db"))
        try {
            val series = runBlocking { library.series.addSeries(SeriesDraft("Windward")) }
            val game = runBlocking { library.games.saveGame(null, GameDraft("Ocean road")) }
            runComposeUiTest {
                setContent { App(library, NoDocuments) }
                fun node(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                node("categorySeries").performClick()
                node("entry-$series").performClick()
                node("seriesLog")
                node("entryBack").performKeyInput { keyDown(Key.CtrlLeft); pressKey(Key.K); keyUp(Key.CtrlLeft) }
                node("libraryQuery").performTextInput("Ocean")
                node("hit-$game")
                node("libraryQuery").performKeyInput { pressKey(Key.DirectionDown); pressKey(Key.Enter) }
                node("gameLog")
                node("entryBack").performClick()
                node("seriesLog").assertExists()
                node("librarySearch").performClick()
                node("libraryQuery").assertTextContains("Ocean").performKeyInput { pressKey(Key.Escape) }
                node("seriesLog").assertExists()
                onNodeWithTag("searchLayer").assertDoesNotExist()
            }
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }
}
