package app.momently

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.*
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class GameStudioTest {
    @Test
    fun distinguishesMissingCountersFromZeroAndSmallValues() {
        val item = StoreGame(GameStore.EPIC, "local", "ns:one", "Test")
        val game = Game("a", GameDraft("Test"), emptyList(), listOf(GameHolding(item, 42L)))
        assertNull(game.knownPlaytimeMinutes)
        assertEquals(0L, game.copy(holdings = listOf(GameHolding(item.copy(minutes = 0), 42L))).knownPlaytimeMinutes)
        assertEquals(1L, game.copy(details = game.details.copy(priorMinutes = 1)).knownPlaytimeMinutes)
    }

    @Test
    fun posterOmitsUnknownTimeButShowsZeroOneMinuteAndFractionalHours() {
        val path = Files.createTempDirectory("game-durations")
        val library = openMediaLibrary(path.resolve("test.db"))
        try {
            val ids = runBlocking {
                val games = listOf(null, 0L, 1L, 150L).mapIndexed { index, minutes ->
                    StoreGame(GameStore.EPIC, "local", "ns:$index", "Game $index", minutes)
                }
                library.games.confirmStoreGames(library.games.previewStoreGames(games))
            }
            runComposeUiTest {
                setContent {
                    WithMetadata(library.enrichment, NoDocuments) { GameShelf(library.games, library.management, null) }
                }
                val expected = listOf(null, "0 min", "1 min", "2.5h")
                assertEquals(expected.size, ids.size)
                for ((id, text) in ids.zip(expected)) {
                    val card = "entry-$id"
                    waitUntil(conditionDescription = card, timeoutMillis = 10000) {
                        onAllNodesWithTag(card).fetchSemanticsNodes().isNotEmpty()
                    }
                    val overlay = onNode(hasTestTag("posterOverlay") and hasAnyAncestor(hasTestTag(card)),
                        useUnmergedTree = true)
                    if (text == null) {
                        overlay.assertDoesNotExist()
                        onNodeWithTag(card).requestFocus()
                        overlay.assertDoesNotExist()
                    } else {
                        overlay.assertExists()
                        onNodeWithTag(card).assertTextContains(text)
                    }
                }
            }
        } finally {
            library.close()
            path.toFile().deleteRecursively()
        }
    }

    @Test
    fun compactDetailsAggregateOnlyExplicitLinksAndOpenFilteredGallery() {
        val path = Files.createTempDirectory("game-studio")
        val library = openMediaLibrary(path.resolve("test.db"))
        try {
            val bytes = ByteArrayOutputStream().apply {
                ImageIO.write(BufferedImage(32, 18, BufferedImage.TYPE_INT_RGB), "png", this)
            }.toByteArray()
            val (id, first, other) = runBlocking {
                val store = StoreGame(GameStore.STEAM, "local", "42", "Meadow", 900)
                val imported = library.games.confirmStoreGames(library.games.previewStoreGames(listOf(store))).single()
                val console = library.games.saveGame(null, GameDraft("Meadow", "Console", priorMinutes = 300))
                library.games.addRelation(GameRelation(console, imported, GameRelationType.OTHER_PLATFORM))
                val first = library.screenshots.add(ScreenshotDraft(console, "sky.png", "Console"), bytes)
                val other = library.screenshots.add(ScreenshotDraft(imported, "night.png", "Desktop"), bytes)
                Triple(console, first, other)
            }
            runComposeUiTest {
                setContent { Box(Modifier.width(390.dp)) { App(library, NoDocuments) } }
                fun node(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                node("categoryGames").performClick()
                node("platformImport").assertExists()
                node("entry-$id").performClick()
                waitUntil(timeoutMillis = 10000) {
                    onAllNodes(hasTestTag("groupMinutes") and hasText("20.0", substring = true))
                        .fetchSemanticsNodes().isNotEmpty()
                }
                node("gameGallery").performClick()
                node("shotOpen-" + first.id).assertExists()
                onNodeWithTag("shotOpen-" + other.id).assertDoesNotExist()
                onNodeWithTag("shotGame").assertDoesNotExist()
                node("shotFilters").performClick()
                node("shotGame").assertIsDisplayed()
                node("shotBack").performClick()
                node("gameLog").assertIsDisplayed()
                node("entryBack").performClick()
                node("entry-$id").assertExists()
            }
        } finally {
            library.close()
            path.toFile().deleteRecursively()
        }
    }
}
