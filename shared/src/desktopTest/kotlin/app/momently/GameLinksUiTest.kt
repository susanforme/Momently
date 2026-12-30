package app.momently

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.momently.data.openMediaLibrary
import app.momently.media.GameDraft
import app.momently.media.GameRelation
import app.momently.media.GameRelationType
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class GameLinksUiTest {
    @Test
    fun selectByPlatformThenFollowTheLinkAndConfirmRemovalFromTheOtherSide() {
        val folder = Files.createTempDirectory("momently-game-links")
        val library = openMediaLibrary(folder.resolve("library.db"))
        try {
            val (base, extra, unrelated) = runBlocking {
                Triple(
                    library.games.saveGame(null, GameDraft("Delta", "PC")),
                    library.games.saveGame(null, GameDraft("Delta", "Handheld", "Pack")),
                    library.games.saveGame(null, GameDraft("Delta", "Console")),
                )
            }
            runComposeUiTest {
                setContent { Box(Modifier.width(390.dp)) { App(library, NoDocuments) } }
                fun await(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                fun click(tag: String) = await(tag).performScrollTo().performClick()
                await("categoryGames").performClick()
                await("entryCollection").performScrollToNode(hasTestTag("entry-$base"))
                await("entry-$base").performClick()
                click("gameLinkAdd")
                await("saveEntry").assertIsNotEnabled()
                onNodeWithTag("gameCandidate-$base").assertDoesNotExist()
                click("gameLinkType-DLC")
                await("gameLinkSearch").performScrollTo().performTextReplacement("HAND")
                onNodeWithTag("gameCandidate-$unrelated").assertDoesNotExist()
                click("gameCandidate-$extra")
                click("saveEntry")
                await("linkedGame-$extra").assertTextContains("DLC")
                assertEquals(GameRelation(extra, base, GameRelationType.DLC_OF),
                    runBlocking { library.games.relations.first().single() })
                click("linkedGame-$extra")
                await("linkedGame-$base").assertTextContains("PC", substring = true)
                click("gameUnlink-$base")
                await("gameUnlinkCancel").performClick()
                await("linkedGame-$base").assertExists()
                click("gameUnlink-$base")
                await("gameUnlinkConfirm").performClick()
                waitUntil(timeoutMillis = 10_000) {
                    onAllNodesWithTag("linkedGame-$base").fetchSemanticsNodes().isEmpty()
                }
                assertTrue(runBlocking { library.games.relations.first().isEmpty() })
                assertEquals(3, runBlocking { library.games.games.first().size })
            }
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }
}
