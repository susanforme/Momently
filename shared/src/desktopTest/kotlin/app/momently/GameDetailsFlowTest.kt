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
class GameDetailsFlowTest {
    @Test
    fun validatesDateOrderAndSavesMetadataAndSessionNote() {
        val folder = Files.createTempDirectory("momently-game-form")
        val library = openMediaLibrary(folder.resolve("library.db"))
        try {
            runComposeUiTest {
                setContent { App(library, NoDocuments) }
                fun await(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                fun fill(tag: String, value: String) = await(tag).performScrollTo().performTextReplacement(value)
                fun save() {
                    await("saveEntry").assertIsEnabled().performScrollTo().performClick()
                    waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("saveEntry").fetchSemanticsNodes().isEmpty() }
                }
                await("categoryGames").performClick()
                await("addEntry").performClick()
                await("addManual").performClick()
                fill("gameTitle", "Hidden Lake")
                await("gameInfo").performScrollTo().performClick()
                fill("gameDeveloper", "Studio")
                fill("gamePublisher", "Hills")
                fill("gameGenre", "Adventure")
                fill("gameRelease", "2023-01-01")
                fill("gameStarted", "2024-02-29")
                fill("gameCompleted", "2024-02-28")
                await("saveEntry").assertIsNotEnabled()
                fill("gameCompleted", "2024-03-01")
                save()
                await("gameLog").performScrollTo().performClick()
                fill("gameDay", "2024-02-29")
                fill("gameHours", "2")
                fill("gameDuration", "60")
                await("saveEntry").assertIsNotEnabled()
                fill("gameDuration", "1")
                fill("gameSessionNote", "Secret passage")
                save()
                await("gameSessionEdit").performScrollTo()
                onNode(hasText("2 hr 1 min") or hasText("2 小时 1 分钟")).assertExists()
                await("gameSessionEdit").performClick()
                await("gameHours").assertTextContains("2")
                await("gameDuration").assertTextContains("1")
                await("gameSessionNote").assertTextContains("Secret passage")
                fill("gameSessionNote", "Lake path")
                save()
            }
            val game = runBlocking { library.games.games.first().single() }
            assertEquals("Hills", game.details.publisher)
            assertEquals(LocalDate(2024, 3, 1), game.details.completedOn)
            assertEquals("Lake path", game.sessions.single().note)
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }
}
