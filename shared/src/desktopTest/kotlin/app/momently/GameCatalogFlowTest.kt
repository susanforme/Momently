package app.momently

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.data.providers.OnlineMetadata
import app.momently.media.GameDraft
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class GameCatalogFlowTest {
    @Test
    fun localCandidateNeedsConfirmationAndPreservesTheGame() {
        val directory = Files.createTempDirectory("catalog-flow")
        val library = openMediaLibrary(directory.resolve("test.db"))
        val service = OnlineMetadata()
        try {
            val draft = GameDraft("Own title", notes = "Note", favorite = true)
            val id = runBlocking { library.games.saveGame(null, draft) }
            runComposeUiTest {
                val sources = EntrySources(library.enrichment, service, NoDocuments)
                setContent {
                    CompositionLocalProvider(LocalSources provides sources) {
                        MomentlyTheme {
                            GameShelf(library.games, library.management, null)
                        }
                    }
                }
                fun node(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                node("entry-$id").performClick()
                node("gameMore").performClick()
                node("gameCatalogOpen").performClick()
                node("catalog-MOBY").performScrollTo().performClick()
                node("gameCatalogTerm").performScrollTo()
                    .performTextInput("""{"game_id":3,"title":"Classic","genres":[{"genre_name":"RPG"}]}""")
                node("gameCatalogSearch").performScrollTo().performClick()
                val confirm = node("gameCatalogConfirm")
                assertEquals(draft, runBlocking { library.games.games.first().single().details })
                confirm.performScrollTo().performClick()
                waitUntil(timeoutMillis = 10000) {
                    runBlocking { library.games.games.first().single().details == draft.copy(genre = "RPG") }
                }
            }
        } finally {
            service.close()
            library.close()
            directory.toFile().deleteRecursively()
        }
    }
}
