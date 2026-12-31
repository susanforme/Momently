package app.momently

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.momently.data.achievementStore
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class AchievementSyncTest {
    private val account = "76561198000000001"
    private val key = "abcd".repeat(8)

    @Test fun desktopSkipDoesNotWriteAndPrivateGamesDoNotInvalidateGoodRows() = sync(false)
    @Test fun compactOneTimeKeyChecksOnlySelectedGames() = sync(true)

    private fun sync(compact: Boolean) {
        val dir = Files.createTempDirectory("achievement-review")
        val db = openMediaLibrary(dir.resolve("library.db"))
        val store = checkNotNull(db.enrichment.achievementStore)
        val calls = mutableListOf<String>()
        val api = object : AchievementSource {
            override suspend fun achievementAccount() = if (compact) null else account
            override suspend fun achievementIcon(appId: String, url: String): ByteArray = error("Unexpected icon")
            override suspend fun steamAchievements(
                accountId: String, appId: String, language: String, key: String,
                known: List<GameAchievement>, refreshSchema: Boolean,
            ): List<GameAchievement> {
                assertEquals(account, accountId)
                assertEquals(if (compact) this@AchievementSyncTest.key else "", key)
                calls.add(appId)
                if (appId == "620") throw StoreHiddenException()
                return listOf(GameAchievement("start", "First", "", false, null, null, true, 1700000000L))
            }
        }
        try {
            val (id, privateId) = runBlocking {
                db.games.confirmStoreGames(db.games.previewStoreGames(listOf(
                    StoreGame(GameStore.STEAM, account, "400", "Portal"),
                    StoreGame(GameStore.STEAM, account, "620", "Portal 2"),
                )))
            }
            runDesktopComposeUiTest(if (compact) 390 else 1100, 844) {
                var open by mutableStateOf(true)
                setContent {
                    CompositionLocalProvider(LocalShellCompact provides compact) {
                        MomentlyTheme { if (open) AchievementSyncDialog(store, api, null) { open = false } }
                    }
                }
                fun node(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 15_000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                fun check() {
                    if (compact) {
                        node("achievementCheck").assertIsNotEnabled()
                        node("achievementSecret").performTextInput(key)
                        node("achievementSyncBody").performScrollToNode(hasTestTag("achievementChoose-$privateId"))
                        node("achievementChoose-$privateId").performClick()
                    }
                    node("achievementCheck").assertIsEnabled().performClick()
                    node("achievementPreview").assertExists()
                    onNodeWithText(key, substring = true, useUnmergedTree = true).assertDoesNotExist()
                    node("achievementChoose-$id").assertIsOn()
                    onNodeWithTag("achievementChoose-$privateId").assertDoesNotExist()
                }
                check()
                node("achievementSkip").performClick()
                waitForIdle()
                assertTrue(runBlocking { store.observe(id).first() }.isEmpty())
                runOnIdle { open = true }
                check()
                node("achievementConfirm").performClick()
                node("achievementSaved").assertExists()
                node("achievementSkip").performClick()
                waitForIdle()
            }
            assertEquals(2, calls.count { it == "400" })
            assertEquals(if (compact) 0 else 2, calls.count { it == "620" })
            assertTrue(runBlocking { store.observe(id).first() }.single().items.single().unlocked)
            assertTrue(runBlocking { store.observe(privateId).first() }.isEmpty())
        } finally {
            db.close()
            dir.toFile().deleteRecursively()
        }
    }
}
