package app.momently

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class WikiGameLookupUiTest {
    @Test
    fun onlyExplicitConfirmationLinksTheCheckedPageAndKeepsPersonalFields() {
        val dir = Files.createTempDirectory("wiki-lookup-ui")
        val library = openMediaLibrary(dir.resolve("games.db"))
        try {
            val steam = requireNotNull(GamePage.Steam.resolve("620"))
            val wiki = MetadataCandidate(ProviderId.WIKIDATA, "Q279446", "Portal 2", "", "mul",
                "https://www.wikidata.org/wiki/Q279446")
            val draft = GameDraft("My edition", notes = "Private")
            val ref = MediaRef(MediaKind.GAME, runBlocking { library.games.saveGame(null, draft, steam) })
            var attempts = 0
            val service = object : MetadataService {
                override suspend fun search(provider: ProviderId, kind: MediaKind, query: String, language: String) =
                    error("Unexpected title search")
                override suspend fun download(source: ArtworkSource, url: String) = error("Unexpected artwork")
                override suspend fun wikiGames(page: MetadataCandidate, language: String): List<MetadataCandidate> {
                    assertEquals(steam, page)
                    return when (++attempts) {
                        1 -> emptyList()
                        2 -> throw ProviderBusyException()
                        3 -> throw java.net.SocketTimeoutException()
                        else -> listOf(wiki)
                    }
                }
            }
            runComposeUiTest {
                setContent { MomentlyTheme { MetadataPanel(ref, draft.title, library.enrichment, service) { null } } }
                fun ready(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                fun click(tag: String) = ready(tag).performScrollTo().performClick()
                ready("metadataOpen").performClick()
                assertEquals(0, attempts)
                click("wikiFind-STEAM")
                onNodeWithTag("wikiMatches").assertTextContains("620", substring = true)
                click("wikiFind-STEAM")
                fun feedback() = onNodeWithTag("metadataNotice").fetchSemanticsNode().config[SemanticsProperties.Text]
                val throttled = feedback()
                click("wikiFind-STEAM")
                assertNotEquals(throttled, feedback())
                onNodeWithTag("wikiMatches").assertDoesNotExist()
                click("wikiFind-STEAM")
                click("wikiMatch-Q279446")
                onNodeWithTag("metadataQuestion").assertTextContains("620", substring = true)
                    .assertTextContains("Q279446", substring = true)
                ready("metadataCancel").performClick()
                assertEquals(listOf(steam), runBlocking { library.enrichment.links(ref).first() })
                click("wikiMatch-Q279446")
                ready("metadataConfirm").performClick()
                ready("metadataUnlink-Q279446")
                onNodeWithTag("wikiFind-STEAM").assertDoesNotExist()
                assertEquals(4, attempts)
            }
            runBlocking {
                assertEquals(draft, library.games.games.first().single().details)
                assertEquals(setOf(steam, wiki), library.enrichment.links(ref).first().toSet())
            }
        } finally {
            library.close()
            dir.toFile().deleteRecursively()
        }
    }
}
