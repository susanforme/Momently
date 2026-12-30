package app.momently

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.data.providers.OnlineMetadata
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class PlatformImportTest {
    private val manifest = """{"DisplayName":"Test","CatalogItemId":"one","CatalogNamespace":"ns","AppName":"app"}"""

    @Test fun batchUsesOnlyExactStoreIdentitiesAndPreservesManualValues() = runBlocking {
        val games = listOf("10", "11").map { id ->
            Game(id, GameDraft("My title", developer = "Personal credit"), emptyList(),
                listOf(GameHolding(StoreGame(GameStore.STEAM, "local", id, "Same"), 1)))
        }
        val checked = mutableListOf<String>()
        val rows = storeSuggestions(games, listOf("10", "11", "10"), {}) { page ->
            checked.add(page.externalId)
            CatalogGame(CatalogIdentity(GameCatalog.WIKI, "4"), "Same", developer = "Remote", genre = "RPG",
                matchedPage = GamePage.Steam.resolve("10"))
        }
        assertEquals(listOf("10", "11"), checked)
        assertEquals("10", rows.single().game.id)
        assertEquals(mapOf(GameFact.GENRE to "RPG"), rows.single().changes)
    }

    @Test fun onlyRecognizedFilesUnderAuthorizedFolderAreRead() = runBlocking {
        val dir = Files.createTempDirectory("momently-scan")
        val service = OnlineMetadata()
        try {
            Files.writeString(dir.resolve("a.item"), manifest)
            Files.writeString(dir.resolve("broken.item"), "{")
            Files.writeString(dir.resolve("unrelated.json"), manifest)
            Files.writeString(dir.resolve("appmanifest_1.acf"), "\"AppState\"\n{\n\"appid\" \"2\"\n}")
            val result = readStoreFolder(dir, GameStore.EPIC) { service.readStoreFile(GameStore.EPIC, "", it) }
            assertEquals(1, result.skipped)
            assertEquals("ns:one", result.games.single().externalId)
            val steam = readStoreFolder(dir, GameStore.STEAM) { service.readStoreFile(GameStore.STEAM, "", it) }
            assertTrue(steam.games.isEmpty())
            assertEquals(1, steam.skipped)
        } finally {
            service.close()
            dir.toFile().deleteRecursively()
        }
    }

    @Test fun previewDistinguishesUpdatesWithinTheSameRoundedHour() {
        val dir = Files.createTempDirectory("momently-store-minutes")
        val library = openMediaLibrary(dir.resolve("sample.db"))
        val account = "76561198000000001"
        val files = object : BackupFiles by NoDocuments {
            override suspend fun open() =
                """{"response":{"games":[{"appid":42,"name":"Lake","playtime_forever":121}]}}"""
        }
        try {
            runBlocking {
                val game = StoreGame(GameStore.STEAM, account, "42", "Lake", 120)
                library.games.confirmStoreGames(library.games.previewStoreGames(listOf(game)))
            }
            runComposeUiTest {
                setContent {
                    WithMetadata(library.enrichment, files) { GameShelf(library.games, library.management, null) }
                }
                fun ready(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                ready("platformImport").performClick()
                ready("storeAccount").performTextReplacement(account)
                ready("storeManual").performClick()
                ready("gameTitle").assertExists()
                ready("cancelEntry").performScrollTo().performClick()
                ready("storeAccount").assertTextContains(account)
                ready("storeFile").performScrollTo().performClick()
                ready("storeRow-42").assert(
                    hasText("2 小时 → 2 小时 1 分钟", substring = true) or
                        hasText("2 hr → 2 hr 1 min", substring = true),
                )
            }
        } finally {
            library.close()
            dir.toFile().deleteRecursively()
        }
    }

    @Test fun previewCancelConfirmAndRepeatFileImport() {
        val dir = Files.createTempDirectory("momently-store-import")
        val library = openMediaLibrary(dir.resolve("sample.db"))
        val service = OnlineMetadata()
        val files = object : BackupFiles by NoDocuments { override suspend fun open() = manifest }
        val sources = EntrySources(library.enrichment, service, files)
        fun records() = runBlocking { library.games.games.first() }
        try {
            runComposeUiTest {
                setContent {
                    CompositionLocalProvider(LocalSources provides sources) {
                        MomentlyTheme { GameShelf(library.games, library.management, null) }
                    }
                }
                fun ready(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 15000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                ready("addEntry").performClick()
                ready("storeEntry").performScrollTo().performClick()
                ready("storeSTEAM").assertIsSelected()
                ready("storeShortcut-STEAM").assertIsEnabled()
                ready("storeShortcut-EPIC").assertIsDisplayed().performClick()
                ready("storeConfirm").assertIsEnabled()
                ready("storeFilter-ADD").performClick().assertIsSelected()
                ready("storeRow-ns:one").assertIsOn().performClick()
                ready("storeConfirm").assertIsNotEnabled()
                ready("storeRow-ns:one").performClick()
                ready("storeFilterTerm").performTextInput("absent")
                onNodeWithTag("storeRow-ns:one").assertDoesNotExist()
                ready("storeFilterTerm").performTextClearance()
                ready("storeRow-ns:one").assertIsOn()
                assertTrue(records().isEmpty())
                ready("storeBack").performClick()
                ready("storeEPIC").assertIsSelected()
                ready("storeLegendary").assertIsDisplayed().performClick()
                ready("storeConfirm").performClick()
                ready("storeSaved")
                assertNull(records().single().holdings.single().item.minutes)
                ready("storeBack").performClick()
                ready("storeEntry").performScrollTo().performClick()
                ready("storeEPIC").performClick()
                ready("storeLegendary").assertIsDisplayed().performClick()
                ready("storeConfirm").assertIsNotEnabled()
                assertEquals(1, records().size)
            }
        } finally {
            service.close()
            library.close()
            dir.toFile().deleteRecursively()
        }
    }
}
