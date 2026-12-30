package app.momently

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.data.providers.OnlineMetadata
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class PlatformImportTest {
    private val manifest = """{"DisplayName":"Test","CatalogItemId":"one","CatalogNamespace":"ns","AppName":"app"}"""

    private fun ComposeUiTest.ready(tag: String): SemanticsNodeInteraction {
        waitUntil(conditionDescription = tag, timeoutMillis = 15_000) {
            onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
        return onNodeWithTag(tag)
    }

    private fun loginSheet(
        supportsEpic: Boolean = true,
        attempt: suspend (GameStore, (String) -> Unit) -> StoreBatch,
        test: ComposeUiTest.(MediaLibrary) -> Unit,
    ) {
        val root = Files.createTempDirectory("momently-login")
        val library = openMediaLibrary(root.resolve("sample.db"))
        val online = OnlineMetadata()
        val service = object : MetadataService by online, PlatformLibrary by online {
            override fun supportsSignIn(store: GameStore) = store == GameStore.STEAM || supportsEpic
            override suspend fun signIn(store: GameStore, showQr: (String) -> Unit) = attempt(store, showQr)
        }
        val sources = EntrySources(library.enrichment, service, NoDocuments)
        try {
            runComposeUiTest {
                setContent {
                    CompositionLocalProvider(LocalSources provides sources) {
                        MomentlyTheme { StoreEntry(library.games, banner = true) {} }
                    }
                }
                ready("platformImport").performClick()
                test(library)
            }
        } finally {
            online.close()
            library.close()
            root.toFile().deleteRecursively()
        }
    }

    @Test fun steamQrIsTransientAndEscapeCancelsBeforeRetryAndExplicitConfirmation() {
        val challenge = "https://s.team/q/1/000000000000000000"
        val stopped = CompletableDeferred<Unit>()
        val game = StoreGame(GameStore.STEAM, "76561198000000001", "42", "Lagoon", 126)
        var attempts = 0
        loginSheet(attempt = { store, showQr ->
            assertEquals(GameStore.STEAM, store)
            if (++attempts == 1) {
                showQr(challenge)
                try { awaitCancellation() } finally { stopped.complete(Unit) }
            }
            StoreBatch(listOf(game))
        }) { library ->
            ready("storeAccount").performTextReplacement(game.accountId)
            ready("storeSecret").performScrollTo().performTextInput("temporary-key")
            ready("storeLoad").assertIsEnabled()
            ready("storeSignIn").performScrollTo().requestFocus().performKeyInput { pressKey(Key.Enter) }
            ready("storeSignInQr").assertIsDisplayed().assert(
                hasContentDescription("Temporary Steam sign-in QR code") or hasContentDescription("本次 Steam 登录二维码"),
            )
            onNodeWithText(challenge, useUnmergedTree = true).assertDoesNotExist()
            onNodeWithTag("storeFile").assertDoesNotExist()
            ready("storeSignInCancel").requestFocus().performKeyInput { pressKey(Key.Escape) }
            waitUntil(timeoutMillis = 5_000) { stopped.isCompleted }
            ready("storeLoad").assertIsNotEnabled()
            onNodeWithTag("storeSignInQr").assertDoesNotExist()
            onNodeWithTag("storeFailure").assertDoesNotExist()
            ready("storeSignIn").performClick()
            ready("storeRow-42").assertIsOn()
            assertTrue(runBlocking { library.games.games.first().isEmpty() })
            ready("storeBack").performClick()
            assertTrue(runBlocking { library.games.games.first().isEmpty() })
            ready("storeSignIn").performClick()
            ready("storeConfirm").performClick()
            ready("storeSaved")
            assertEquals(game, runBlocking { library.games.games.first().single().holdings.single().item })
            val json = runBlocking { library.backup.exportJson() }
            assertFalse(challenge in json || "temporary-key" in json)
        }
    }

    @Test fun epicExplainsMissingDependenciesThenAllowsCancelAndRetry() {
        var attempts = 0
        val game = StoreGame(GameStore.EPIC, "test-account", "ns:one", "Ocean", 80)
        loginSheet(attempt = { store, _ ->
            assertEquals(GameStore.EPIC, store)
            when (++attempts) {
                1 -> throw StoreSignInUnavailableException()
                2 -> throw StoreSignInCancelledException()
                else -> StoreBatch(listOf(game))
            }
        }) { library ->
            ready("storeEPIC").performClick()
            ready("storeSignIn").performClick()
            ready("storeEpicSetup").assertExists()
            onAllNodesWithText("legendary-gl[webview]==0.21.1", substring = true).assertCountEquals(2)
            ready("storeFile").assertIsEnabled()
            ready("storeSignIn").performClick()
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("storeFailure").fetchSemanticsNodes().isEmpty() }
            ready("storeSignIn").performClick()
            ready("storeRow-ns:one").assertIsOn()
            assertTrue(runBlocking { library.games.games.first().isEmpty() })
            ready("storeConfirm").performClick()
            ready("storeSaved")
            assertEquals(game, runBlocking { library.games.games.first().single().holdings.single().item })
        }
    }

    @Test fun steamErrorsDoNotExposeChallengesAndEpicKeepsFileFallbackWithoutLogin() {
        val privateDetail = "sensitive-failure"
        loginSheet(supportsEpic = false, attempt = { _, showQr ->
            showQr(privateDetail)
            throw IllegalStateException(privateDetail)
        }) { library ->
            ready("storeSignIn").performClick()
            ready("storeFailure").assertIsDisplayed()
            onNodeWithText(privateDetail, substring = true, useUnmergedTree = true).assertDoesNotExist()
            onNodeWithTag("storeSignInQr").assertDoesNotExist()
            ready("storeSignIn").assertIsEnabled()
            ready("storeEPIC").performClick()
            onNodeWithTag("storeSignIn").assertDoesNotExist()
            onNodeWithTag("storeFailure").assertDoesNotExist()
            ready("storeFile").assertIsEnabled()
            assertTrue(runBlocking { library.games.games.first().isEmpty() })
        }
    }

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
                ready("platformImport").performClick()
                ready("storeAccount").performTextReplacement(account)
                ready("storeFile").performClick()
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
                ready("addEntry").performClick()
                ready("storeEntry").performScrollTo().performClick()
                ready("storeEPIC").performClick()
                ready("storeFile").assertIsDisplayed().performClick()
                ready("storeConfirm").assertIsEnabled()
                ready("storeFilter-ADD").performClick()
                ready("storeRow-ns:one").assertIsOn().performClick()
                ready("storeConfirm").assertIsNotEnabled()
                ready("storeRow-ns:one").performClick()
                ready("storeFilterTerm").performTextInput("absent")
                onNodeWithTag("storeRow-ns:one").assertDoesNotExist()
                ready("storeFilterTerm").performTextClearance()
                ready("storeRow-ns:one").assertIsOn()
                assertTrue(records().isEmpty())
                ready("storeBack").performClick()
                ready("storeFile").assertIsDisplayed().performClick()
                ready("storeConfirm").performClick()
                ready("storeSaved")
                assertNull(records().single().holdings.single().item.minutes)
                ready("storeBack").performClick()
                ready("storeEntry").performScrollTo().performClick()
                ready("storeEPIC").performClick()
                ready("storeFile").assertIsDisplayed().performClick()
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
