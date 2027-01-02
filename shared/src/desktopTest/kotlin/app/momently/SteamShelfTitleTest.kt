package app.momently

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.momently.data.SteamTitle
import app.momently.data.saveSteamTitles
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class SteamShelfTitleTest {
    private val names = listOf(SteamTitle("620", "en", "Portal 2"), SteamTitle("620", "zh-Hans", "传送门 2"))

    @Test fun localizedHoldingAndLinkedNamesRespectTheUsersTitleAndEdition() {
        val zh = GameTitles(mapOf("a" to names), "zh")
        val en = GameTitles(mapOf("a" to names), "en")
        val holding = GameHolding(StoreGame(GameStore.STEAM, "local", "620", "Portal Two"), 1)
        val imported = Game("a", GameDraft("Portal Two"), emptyList(), listOf(holding))
        assertEquals("传送门 2", zh.primary(imported))
        assertEquals("Portal 2", en.primary(imported))
        val linked = Game("a", GameDraft("Portal®  2"), emptyList())
        assertEquals("传送门 2", zh.primary(linked))
        assertEquals("Portal 2", en.primary(linked.copy(details = GameDraft("传送门 2"))))
        val renamed = imported.copy(details = GameDraft("Portal 2 – Collector Edition"))
        assertEquals(renamed.details.title, zh.primary(renamed))
        val custom = imported.copy(details = imported.details.copy(customTitle = "My choice"))
        assertEquals("My choice", zh.primary(custom))
        assertEquals("My choice", en.primary(custom))
        assertTrue(zh.matches(renamed, "传送门"))
        assertTrue(zh.matches(renamed, "collector"))
        assertEquals(listOf("Portal 2", "传送门 2"), zh.alternatives(renamed, "Portal 2"))
        assertEquals("Portal Two", zh.primary(imported.copy(id = "b")))
    }

    @Test fun arrivingNamesRefreshAnActiveShelfQueryAndLanguageChangesKeepTheOriginalEditable() {
        val root = Files.createTempDirectory("steam-title-shelf")
        val library = openMediaLibrary(root.resolve("library.db"))
        try {
            val id = runBlocking {
                val item = StoreGame(GameStore.STEAM, "local", "620", "Portal 2")
                library.games.confirmStoreGames(library.games.previewStoreGames(listOf(item))).single()
            }
            val appearance = AppearanceState(object : AppearanceStore {
                override fun read(key: String): String? = null
                override fun write(key: String, value: String) = Unit
            })
            appearance.selectMetadataLanguage(LanguageChoice.Chinese)
            appearance.data.select(MediaKind.GAME, listOf(ProviderId.STEAM))
            appearance.data.chooseAutoCovers(false)
            val service = object : MetadataService {
                override suspend fun search(provider: ProviderId, kind: MediaKind, query: String, language: String) =
                    error("Unexpected search")
                override suspend fun download(source: ArtworkSource, url: String) = error("Unexpected image request")
            }
            val sources = EntrySources(library.enrichment, service, NoDocuments)
            runDesktopComposeUiTest(1120, 844) {
                setContent {
                    CompositionLocalProvider(LocalAppearance provides appearance, LocalSources provides sources) {
                        MomentlyTheme { GameShelf(library.games, library.management, null) }
                    }
                }
                fun node(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                // The service has no localized result, so the original is the final fallback.
                waitUntil(timeoutMillis = 10_000) {
                    onAllNodes(hasTestTag("entry-$id") and hasText("Portal 2")).fetchSemanticsNodes().isNotEmpty()
                }
                node("entrySearch").performTextReplacement("传送门")
                onNodeWithTag("entry-$id").assertDoesNotExist()
                runBlocking { library.enrichment.saveSteamTitles(names) }
                node("entry-$id").assertTextContains("传送门 2")
                runOnIdle { appearance.selectMetadataLanguage(LanguageChoice.English) }
                node("entry-$id").assertTextContains("Portal 2")
                runOnIdle { appearance.selectMetadataLanguage(LanguageChoice.Chinese) }
                node("entrySearch").performTextReplacement("portal")
                node("entry-$id").assertTextContains("传送门 2").performClick()
                node("gameArchiveTitle").assertTextEquals("传送门 2")
                node("gameOtherTitles").assertTextEquals("Portal 2")
                node("gameEdit").performClick()
                node("gameTitle").assertTextContains("Portal 2")
                fun rename(value: String, expected: String) {
                    node("gameCustomTitle").performScrollTo().performTextReplacement(value)
                    node("saveEntry").performScrollTo().performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("saveEntry").fetchSemanticsNodes().isEmpty() &&
                            onAllNodes(hasTestTag("gameArchiveTitle") and hasText(expected)).fetchSemanticsNodes().isNotEmpty()
                    }
                }
                rename("我的解谜之旅", "我的解谜之旅")
                runOnIdle { appearance.selectMetadataLanguage(LanguageChoice.English) }
                node("gameArchiveTitle").assertTextEquals("我的解谜之旅")
                node("gameOtherTitles").assertTextContains("Portal 2", substring = true)
                runBlocking {
                    for (term in listOf("我的解谜", "Portal 2", "传送门")) {
                        val hit = library.search(term).first().single()
                        assertEquals(id, hit.id)
                        assertEquals("我的解谜之旅", hit.title)
                    }
                }
                node("gameEdit").performClick()
                node("gameTitle").assertTextContains("Portal 2")
                rename("", "Portal 2")
            }
            assertEquals("Portal 2", runBlocking { library.games.games.first().single().details.title })
        } finally {
            library.close()
            root.toFile().deleteRecursively()
        }
    }
}
