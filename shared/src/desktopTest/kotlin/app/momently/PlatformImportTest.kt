package app.momently

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.data.providers.OnlineMetadata
import app.momently.media.*
import app.momently.resources.*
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
        files: BackupFiles = NoDocuments,
        sessions: MutableMap<GameStore, String> = mutableMapOf(),
        appearance: AppearanceState? = null,
        onLanguage: (String) -> Unit = {},
        beforeTitle: suspend (String) -> Unit = {},
        sync: suspend (GameStore) -> StoreBatch = { error("Unexpected sync") },
        attempt: suspend (GameStore, (String) -> Unit) -> StoreBatch,
        test: ComposeUiTest.(MediaLibrary) -> Unit,
    ) {
        val root = Files.createTempDirectory("momently-login")
        val library = openMediaLibrary(root.resolve("sample.db"))
        val online = OnlineMetadata()
        val service = object : MetadataService by online, PlatformLibrary by online {
            override suspend fun steamDetails(id: String, language: String): EntrySuggestion {
                beforeTitle(language)
                return EntrySuggestion(checkNotNull(GamePage.Steam.resolve(id)).copy(
                    title = if (language.startsWith("zh")) "泻湖" else "Lagoon"))
            }
            override suspend fun wikiGames(page: MetadataCandidate, language: String) =
                fail("Steam imports must not request Wikidata titles")
            override fun supportsSignIn(store: GameStore) = store == GameStore.STEAM || supportsEpic
            override suspend fun signedInAccount(store: GameStore) = sessions[store]
            override suspend fun syncSignedIn(store: GameStore, language: String): StoreBatch {
                onLanguage(language)
                return sync(store)
            }
            override suspend fun forgetSignIn(store: GameStore) { sessions.remove(store) }
            override suspend fun signIn(
                store: GameStore, remember: Boolean, language: String, showQr: (String) -> Unit,
            ): StoreBatch {
                onLanguage(language)
                return attempt(store, showQr).also { if (remember) sessions[store] = it.games.first().accountId }
            }
        }
        val sources = EntrySources(library.enrichment, service, files)
        try {
            runComposeUiTest {
                setContent {
                    CompositionLocalProvider(LocalSources provides sources, LocalAppearance provides appearance) {
                        MomentlyTheme { StoreEntry(library.games) {} }
                    }
                }
                ready("storeEntry").performClick()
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
            ready("storeRememberSignIn").assertIsOff()
            ready("storeAccount").performTextReplacement(game.accountId)
            ready("storeSecret").performScrollTo().performTextInput("temporary-key")
            ready("storeLoad").assertIsEnabled()
            ready("storeSignIn").performScrollTo().requestFocus().performKeyInput { pressKey(Key.Enter) }
            ready("storeSignInQr").assertIsDisplayed().assert(
                hasContentDescription("Temporary Steam sign-in QR code") or hasContentDescription("本次 Steam 登录二维码"),
            )
            onNodeWithText(challenge, useUnmergedTree = true).assertDoesNotExist()
            onNodeWithTag("storeLegendary").assertDoesNotExist()
            ready("storeSignInCancel").requestFocus().performKeyInput { pressKey(Key.Escape) }
            waitUntil(timeoutMillis = 5_000) { stopped.isCompleted }
            ready("storeLoad").assertIsNotEnabled()
            onNodeWithTag("storeSignInQr").assertDoesNotExist()
            onNodeWithTag("storeFailure").assertDoesNotExist()
            ready("storeSignIn").performClick()
            ready("storeRow-42").assertIsOn().assert(
                hasText("Playing", substring = true) or hasText("在玩", substring = true),
            )
            assertTrue(runBlocking { library.games.games.first().isEmpty() })
            ready("storeBack").performClick()
            ready("storeRememberSignIn").assertIsOff()
            onNodeWithTag("storeSignedInAccount").assertDoesNotExist()
            assertTrue(runBlocking { library.games.games.first().isEmpty() })
            ready("storeSignIn").performClick()
            ready("storeConfirm").performClick()
            ready("storeSaved")
            val imported = runBlocking { library.games.games.first().single() }
            assertEquals(game, imported.holdings.single().item)
            assertEquals(GameStatus.PLAYING, imported.details.status)
            val json = runBlocking { library.backup.exportJson() }
            assertFalse(challenge in json || "temporary-key" in json)
        }
    }

    @Test fun reviewingAPlaytimeRegressionOnlySelectsItUntilBatchConfirmation() {
        val game = StoreGame(GameStore.STEAM, "76561198000000001", "42", "Lagoon", 120)
        loginSheet(attempt = { _, _ -> StoreBatch(listOf(game.copy(minutes = 90))) }) { library ->
            runBlocking { library.games.confirmStoreGames(library.games.previewStoreGames(listOf(game))) }
            ready("storeSignIn").performScrollTo().performClick()
            ready("storeRow-42").assertIsOff()
            ready("storeConfirm").assertIsNotEnabled()
            ready("storeInspect-42").performClick()
            ready("storeInspectSelect").performClick()
            ready("storeRow-42").assertIsOn()
            ready("storeConfirm").assertIsEnabled()
            assertEquals(game, runBlocking { library.games.games.first().single().holdings.single().item })
        }
    }

    @Test fun epicOffersFileFallbackWithoutClientSetupThenAllowsCancelAndRetry() {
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
            ready("storeFailure").assertExists()
            onNodeWithText("http://127.0.0.1:47631/epic/callback").assertDoesNotExist()
            onNodeWithText("MOMENTLY_EPIC_CLIENT_ID\nMOMENTLY_EPIC_CLIENT_SECRET").assertDoesNotExist()
            ready("storeLegendary").assertIsEnabled()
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

    @Test fun cachedEpicStillSyncsAndCanBeForgottenWithNewSignInDisabled() {
        val sessions = mutableMapOf(GameStore.EPIC to "saved")
        loginSheet(supportsEpic = false, sessions = sessions, sync = { store ->
            assertEquals(GameStore.EPIC, store)
            StoreBatch(listOf(StoreGame(store, "saved", "ns:one", "Lake", 51)))
        }, attempt = { _, _ -> fail("Unexpected browser") }) { library ->
            ready("storeEPIC").performClick()
            ready("storeSyncSignedIn").performClick()
            ready("storeRow-ns:one").assertIsOn()
            ready("storeBack").performClick()
            ready("storeForgetSignIn").performClick()
            ready("storeForgetSignInConfirm").performClick()
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("storeSignedInAccount").fetchSemanticsNodes().isEmpty() }
            onNodeWithTag("storeSignIn").assertDoesNotExist()
            assertTrue(sessions.isEmpty())
            assertTrue(runBlocking { library.games.games.first().isEmpty() })
        }
    }

    @Test fun localEpicCanRetryAndRequiresConfirmationWithoutAnyLogin() {
        var attempts = 0
        val files = object : BackupFiles by NoDocuments, StoreFolderPicker {
            override val epicImport = LocalStoreImport(
                Res.string.store_heroic_title, Res.string.store_heroic_help, Res.string.store_heroic_failure,
            ) { account ->
                assertEquals("demo", account)
                if (++attempts == 1) error("private-file-name")
                StoreBatch(listOf(StoreGame(GameStore.EPIC, account, "ns:one", "Lake", 121)))
            }
            override suspend fun pickFolder(store: GameStore, read: suspend (String) -> StoreBatch) = fail("Unexpected scan")
        }
        loginSheet(supportsEpic = false, files = files, attempt = { _, _ -> fail("Unexpected browser") }) { library ->
            onNodeWithTag("storeLocalEpic").assertDoesNotExist()
            ready("storeEPIC").performClick()
            onNodeWithTag("storeSignIn").assertDoesNotExist()
            ready("storeAccount").performTextReplacement("demo")
            ready("storeLocalEpic").performScrollTo().performClick()
            ready("storeFailure").assertTextContains("Heroic", substring = true)
            onNodeWithText("private-file-name", substring = true).assertDoesNotExist()
            ready("storeLocalEpic").performScrollTo().performClick()
            ready("storeRow-ns:one").assertIsOn()
            assertTrue(runBlocking { library.games.games.first().isEmpty() })
            ready("storeConfirm").performClick()
            ready("storeSaved")
            assertEquals(121L, runBlocking { library.games.games.first().single().holdings.single().item.minutes })
        }
    }

    @Test fun steamPreviewWaitsForChineseAndShowsItBeforeTheEnglishAliasArrives() {
        val appearance = AppearanceState(object : AppearanceStore {
            override fun read(key: String): String? = null
            override fun write(key: String, value: String) {}
        }).apply { selectMetadataLanguage(LanguageChoice.Chinese) }
        val game = StoreGame(GameStore.STEAM, "76561198000000001", "42", "Lagoon", 126)
        val started = CompletableDeferred<Unit>()
        val chinese = CompletableDeferred<Unit>()
        val english = CompletableDeferred<Unit>()
        loginSheet(appearance = appearance, beforeTitle = { language ->
            if (language.startsWith("zh")) {
                started.complete(Unit)
                chinese.await()
            } else english.await()
        }, attempt = { _, _ -> StoreBatch(listOf(game)) }) {
            ready("storeSignIn").performClick()
            ready("storeRow-42").assertIsOn()
            waitUntil(timeoutMillis = 10_000) { started.isCompleted }
            ready("storeRow-42").assert(!hasText("Lagoon", substring = true))
            chinese.complete(Unit)
            waitUntil(timeoutMillis = 10_000) {
                onAllNodesWithText("泻湖 / Lagoon").fetchSemanticsNodes().isNotEmpty()
            }
            english.complete(Unit)
        }
    }

    @Test fun rememberedLoginRequiresOptInAndSyncAlwaysOpensAReview() {
        val account = "76561198000000001"
        val game = StoreGame(GameStore.STEAM, account, "42", "Lagoon", 126)
        val sessions = mutableMapOf(GameStore.EPIC to "epic-account")
        val appearance = AppearanceState(object : AppearanceStore {
            override fun read(key: String): String? = null
            override fun write(key: String, value: String) {}
        }).apply { selectMetadataLanguage(LanguageChoice.Chinese) }
        val languages = mutableListOf<String>()
        loginSheet(sessions = sessions, appearance = appearance, onLanguage = { languages += it }, sync = { store ->
            assertEquals(GameStore.STEAM, store)
            StoreBatch(listOf(game.copy(minutes = 155)))
        }, attempt = { _, _ -> StoreBatch(listOf(game)) }) { library ->
            ready("storeRememberSignIn").assertIsOff().performClick()
            ready("storeSignIn").performClick()
            ready("storeRow-42").assertIsOn()
            waitUntil(timeoutMillis = 10_000) {
                onAllNodesWithText("泻湖 / Lagoon").fetchSemanticsNodes().isNotEmpty()
            }
            ready("storeFilterTerm").performTextReplacement("泻湖")
            ready("storeRow-42").assertIsOn()
            ready("storeBack").performClick()
            ready("storeSignedInAccount").assertTextContains(account, substring = true)
            ready("storeRememberSignIn").assertIsOff()
            runOnIdle { appearance.selectMetadataLanguage(LanguageChoice.English) }
            ready("storeSyncSignedIn").performClick()
            ready("storeRow-42").assertIsOn()
            runOnIdle { assertEquals(listOf("zh", "en"), languages) }
            assertTrue(runBlocking { library.games.games.first().isEmpty() })
            ready("storeConfirm").performClick()
            ready("storeSaved")
            assertEquals(155L, runBlocking { library.games.games.first().single().holdings.single().item.minutes })
            ready("storeBack").performClick()
            ready("storeEntry").performClick()
            ready("storeForgetSignIn").performClick()
            ready("storeForgetSignInConfirm").performClick()
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("storeSignedInAccount").fetchSemanticsNodes().isEmpty() }
            ready("storeSecret").assertExists()
            ready("storeEPIC").performClick()
            ready("storeSignedInAccount").assertTextContains("epic-account", substring = true)
            assertEquals(mapOf(GameStore.EPIC to "epic-account"), sessions)
            assertEquals(1, runBlocking { library.games.games.first().size })
        }
    }

    @Test fun expiredLoginAndUnavailableSecureStorageAllowOneTimeRetry() {
        val sessions = mutableMapOf(GameStore.EPIC to "expired")
        val game = StoreGame(GameStore.EPIC, "new-account", "ns:two", "Lake", 42)
        var attempts = 0
        loginSheet(sessions = sessions, sync = { store ->
            sessions.remove(store)
            throw StoreSessionExpiredException()
        }, attempt = { _, _ ->
            if (++attempts == 1) throw StoreCredentialException()
            StoreBatch(listOf(game))
        }) { library ->
            ready("storeEPIC").performClick()
            ready("storeSyncSignedIn").performClick()
            ready("storeFailure").assert(hasText("expired", substring = true) or hasText("已过期", substring = true))
            ready("storeRememberSignIn").assertIsOff().performClick()
            ready("storeSignIn").performClick()
            ready("storeFailure").assert(hasText("secure storage", substring = true) or hasText("安全存储", substring = true))
            ready("storeRememberSignIn").assertIsOff()
            ready("storeSignIn").performClick()
            ready("storeRow-ns:two").assertIsOn()
            assertTrue(sessions.isEmpty())
            assertTrue(runBlocking { library.games.games.first().isEmpty() })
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
            ready("storeLegendary").assertIsEnabled()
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

    @Test fun folderReviewShowsTheRealDirectoryAndCancellingReselectionKeepsThePreview() {
        val dir = Files.createTempDirectory("momently-epic-preview")
        val library = openMediaLibrary(dir.resolve("sample.db"))
        var picks = 0
        val files = object : BackupFiles by NoDocuments, StoreFolderPicker {
            override val epicImport = LocalStoreImport(
                Res.string.store_heroic_title, Res.string.store_heroic_help, Res.string.store_heroic_failure,
            ) { fail("Unexpected Heroic import") }
            override suspend fun pickFolder(store: GameStore, read: suspend (String) -> StoreBatch): StoreFolderResult? {
                assertEquals(GameStore.EPIC, store)
                return if (++picks == 1) StoreFolderResult(read(manifest), "/games/MyEpic") else null
            }
        }
        try {
            runDesktopComposeUiTest(1280, 900) {
                setContent {
                    WithMetadata(library.enrichment, files) { GameShelf(library.games, library.management, null) }
                }
                ready("platformImport").performClick()
                ready("storeShortcut-EPIC").performClick()
                ready("storeRow-ns:one").assertIsOn().assert(hasText("仅持有记录") or hasText("Ownership only"))
                onNodeWithTag("storeDirectory", useUnmergedTree = true).assertTextContains("/games/MyEpic")
                ready("storeRow-ns:one").performClick()
                ready("storeShortcut-EPIC").performClick()
                waitUntil(timeoutMillis = 5_000) { picks == 2 }
                onNodeWithTag("storeDirectory", useUnmergedTree = true).assertTextContains("/games/MyEpic")
                ready("storeRow-ns:one").assertIsOff()
                ready("storeBack").performClick()
                onNodeWithTag("storeDirectory", useUnmergedTree = true).assertDoesNotExist()
                assertTrue(runBlocking { library.games.games.first().isEmpty() })
            }
        } finally {
            library.close()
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
