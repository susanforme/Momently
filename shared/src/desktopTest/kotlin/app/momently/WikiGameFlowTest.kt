package app.momently

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class WikiGameFlowTest {
    private val wiki = MetadataCandidate(
        ProviderId.WIKIDATA, "Q42", "岛屿", "简体中文", "zh-hans", "https://www.wikidata.org/wiki/Q42",
    )
    private val steam = requireNotNull(GamePage.Steam.resolve("12345"))
    private val igdb = requireNotNull(GamePage.Igdb.resolve("island"))

    private inner class Lookup : MetadataService {
        val searches = mutableListOf<String>()
        val languages = mutableListOf<String>()
        var busy = false

        override suspend fun search(
            provider: ProviderId, kind: MediaKind, query: String, language: String,
        ): List<MetadataCandidate> {
            assertEquals(ProviderId.WIKIDATA, provider)
            assertEquals(MediaKind.GAME, kind)
            assertEquals("zh", language)
            searches.add(query)
            return listOf(wiki)
        }

        override suspend fun wikiFacts(kind: MediaKind, itemId: String, language: String): WikiFacts {
            assertEquals(MediaKind.GAME, kind)
            assertEquals(wiki.externalId, itemId)
            languages.add(language)
            if (busy) throw ProviderBusyException()
            return WikiFacts(
                developers = listOf("Studio"), platforms = listOf("PC"), genres = listOf("Adventure"),
                gamePages = listOf(steam, igdb),
            )
        }

        override suspend fun download(source: ArtworkSource, url: String): Artwork =
            error("Page review must never request artwork")
    }

    private fun ComposeUiTest.ready(tag: String): SemanticsNodeInteraction {
        waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
            onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        return onNodeWithTag(tag)
    }

    private fun ComposeUiTest.click(tag: String) = ready(tag).performScrollTo().performClick()

    @Test
    fun gameDraftReviewsInTheSelectedLanguageAndDoesNotCommitSuggestionsOrOverwriteEdits() {
        val folder = Files.createTempDirectory("momently-wiki-draft")
        val library = openMediaLibrary(folder.resolve("library.db"))
        try {
            val service = Lookup()
            val sources = EntrySources(library.enrichment, service, NoDocuments)
            runComposeUiTest {
                setContent {
                    CompositionLocalProvider(LocalSources provides sources) {
                        MomentlyTheme { GameShelf(library.games, library.management, null) }
                    }
                }
                ready("addEntry").performClick()
                ready("addManual").performClick()
                ready("gameTitle").performTextInput("My edition")
                ready("gamePlatform").performTextInput("Handheld")
                click("entryLookup")
                click("metadataProvider-WIKIDATA")
                click("metadataLanguage-zh")
                click("metadataSearch")
                click("pickSource-Q42")
                ready("gameTitle").assertTextContains("My edition")
                assertTrue(service.languages.isEmpty())
                click("wikiLoad")
                click("wiki-Developer-0")
                onNodeWithTag("wiki-Platform-0").assertIsNotEnabled()
                ready("wikiApply").performClick()
                ready("gameDeveloper").assertTextContains("Studio").performScrollTo().performTextReplacement("My studio")
                click("wikiLoad")
                click("wiki-Genre-0")
                onNodeWithTag("wiki-Developer-0").assertIsNotEnabled()
                onNodeWithTag("wikiKept-Developer").assertTextContains("My studio", substring = true)
                ready("wikiCancel").performClick()
                ready("gameDeveloper").assertTextContains("My studio")
                onNodeWithTag("gameGenre").assert(!hasText("Adventure"))
                assertTrue(runBlocking { library.games.games.first().isEmpty() })
                click("saveEntry")
                ready("gameMore").performClick()
                ready("metadataOpen")
                assertEquals(listOf("My edition"), service.searches)
                assertEquals(listOf("zh", "zh"), service.languages)
            }
            runBlocking {
                val game = library.games.games.first().single()
                assertEquals(GameDraft("My edition", platform = "Handheld", developer = "My studio"), game.details)
                val ref = MediaRef(MediaKind.GAME, game.id)
                assertEquals(listOf(wiki), library.enrichment.links(ref).first())
                assertNull(library.enrichment.artwork(ref).first())
            }
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun gamePagesRequireFreshReviewAndSeparateConfirmationForEachProvider() {
        val folder = Files.createTempDirectory("momently-wiki-pages")
        val library = openMediaLibrary(folder.resolve("library.db"))
        try {
            val service = Lookup()
            val draft = GameDraft("Personal edition", notes = "Private note")
            val original = requireNotNull(GamePage.Steam.resolve("67890"))
            val ref = runBlocking {
                val ref = MediaRef(MediaKind.GAME, library.games.saveGame(null, draft, wiki))
                library.enrichment.link(ref, original)
                ref
            }
            fun links() = runBlocking { library.enrichment.links(ref).first().toSet() }
            runComposeUiTest {
                setContent { MomentlyTheme { MetadataPanel(ref, draft.title, library.enrichment, service) { null } } }
                ready("metadataOpen").performClick()
                ready("wikiGamePages")
                assertTrue(service.languages.isEmpty())
                click("wikiGamePages")
                click("wikiPage-12345")
                onNodeWithTag("metadataQuestion").assertTextContains("67890", substring = true)
                    .assertTextContains("12345", substring = true).assertTextContains("Q42", substring = true)
                ready("metadataCancel").performClick()
                click("wikiHidePages")
                onNodeWithTag("wikiPage-12345").assertDoesNotExist()
                assertEquals(setOf(wiki, original), links())

                click("wikiGamePages")
                ready("wikiPage-island")
                service.busy = true
                click("wikiGamePages")
                onNodeWithTag("metadataNotice").assertExists()
                onNodeWithTag("wikiPage-island").assertDoesNotExist()
                assertEquals(setOf(wiki, original), links())

                service.busy = false
                click("wikiGamePages")
                click("wikiPage-12345")
                ready("metadataConfirm").performClick()
                ready("metadataUnlink-12345")
                assertEquals(setOf(wiki, steam), links())
                click("wikiGamePages")
                ready("wikiPage-island")
                onNodeWithTag("wikiPage-12345").assertIsNotEnabled()
                click("wikiPage-island")
                ready("metadataConfirm").performClick()
                ready("metadataUnlink-island")
                assertTrue(service.searches.isEmpty())
            }
            assertEquals(setOf(wiki, steam, igdb), links())
            assertEquals(draft, runBlocking { library.games.games.first().single().details })
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }
}
