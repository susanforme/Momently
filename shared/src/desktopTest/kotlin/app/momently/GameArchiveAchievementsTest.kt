package app.momently

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.Test
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
class GameArchiveAchievementsTest {
    private val first = "76561198000001234"
    private val second = "76561198000005678"
    private val time = 1_735_795_200L
    private val hidden = GameAchievement("secret", "Spoiler", "Do not reveal", true, null, null, false, null)
    private val earned = GameAchievement("first", "初次见面", "踏上旅途", false, null, null, true, time)
    private val visible = GameAchievement("next", "Next mission", "Keep playing", false, null, null, false, null)

    @Test fun desktopHidesSecretsAndFiltersPerAccount() = exercise(1100)

    @Test fun phoneHidesSecretsAndFiltersPerAccount() = exercise(360)

    private fun exercise(width: Int) {
        val dir = Files.createTempDirectory("achievement-board")
        val db = openMediaLibrary(dir.resolve("library.db"))
        try {
            val snapshots = listOf(
                GameAchievementSet(first, "620", "zh-Hans", time + 20, listOf(earned, visible, hidden)),
                GameAchievementSet(second, "620", "en", time + 10, listOf(hidden.copy(unlocked = true))),
                GameAchievementSet(first, "400", "en", time, List(21) { visible.copy(code = "id$it", name = "Item $it") }),
            )
            runDesktopComposeUiTest(width, 768) {
                setContent {
                    CompositionLocalProvider(LocalShellCompact provides (width < 840)) {
                        WithMetadata(db.enrichment, NoDocuments) {
                            Column(Modifier.verticalScroll(rememberScrollState())) { AchievementBoard(snapshots) }
                        }
                    }
                }
                fun click(tag: String) = onNodeWithTag(tag).performScrollTo().performClick()
                fun choose(index: Int) {
                    click("achievementAccount")
                    onNodeWithTag("achievementAccount$index").performClick()
                }
                onNodeWithTag("achievementAccount").assertTextContains("…1234", substring = true)
                onNodeWithText(first, substring = true, useUnmergedTree = true).assertDoesNotExist()
                onNodeWithTag("achievementProgress").assert(SemanticsMatcher.expectValue(
                    SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo(1f / 3, 0f..1f)))
                onNodeWithText("初次见面").assertExists()
                onNodeWithText("踏上旅途").assertExists()
                val local = Instant.fromEpochSeconds(time).toLocalDateTime(TimeZone.currentSystemDefault())
                onAllNodesWithText(local.date.toString(), substring = true, useUnmergedTree = true)
                    .assertCountEquals(2)
                onNodeWithText("Spoiler", useUnmergedTree = true).assertDoesNotExist()
                onNodeWithText("Do not reveal", useUnmergedTree = true).assertDoesNotExist()
                click("achievementFilterUnlocked")
                onNodeWithText("Next mission").assertDoesNotExist()
                click("achievementFilterLocked")
                onNodeWithText("初次见面").assertDoesNotExist()
                onNodeWithText("Next mission").assertExists()
                choose(1)
                onNodeWithTag("achievementFilterAll").assertIsSelected()
                onNodeWithText("Spoiler").assertExists()
                onNodeWithText("Do not reveal").assertExists()
                onNodeWithText("1970-", substring = true).assertDoesNotExist()
                click("achievementFilterLocked")
                onNodeWithTag("achievementNoMatches").assertExists()
                choose(2)
                onNodeWithTag("achievementAccount").assertTextContains("AppID 400", substring = true)
                onNodeWithText("Item 20").assertDoesNotExist()
                click("achievementNext")
                onNodeWithText("Item 20").assertExists()
                onNodeWithTag("achievementNext").assertIsNotEnabled()
                click("achievementPrev")
                onNodeWithText("Item 0").assertExists()
            }
        } finally {
            db.close()
            dir.toFile().deleteRecursively()
        }
    }

    @Test fun detailObservesLinksWithoutTriggeringASync() {
        val dir = Files.createTempDirectory("achievement-entry")
        val db = openMediaLibrary(dir.resolve("library.db"))
        try {
            val id = runBlocking { db.games.saveGame(null, GameDraft("Portal 2")) }
            runDesktopComposeUiTest(390, 844) {
                setContent { App(db, NoDocuments) }
                fun await(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                await("categoryGames").performClick()
                await("entry-$id").performClick()
                await("gameTabAchievements").performScrollTo().performClick().assertIsSelected()
                await("achievementLink").assertHasClickAction()
                val ref = MediaRef(MediaKind.GAME, id)
                runBlocking { db.enrichment.link(ref, checkNotNull(GamePage.Steam.resolve("620"))) }
                await("achievementPending").performScrollTo().assertIsDisplayed()
                onNodeWithText("AppID 620", substring = true).assertExists()
                runBlocking { db.enrichment.unlink(ref, ProviderId.STEAM) }
                await("achievementNotLinked").assertExists()
                onNodeWithTag("achievementPending").assertDoesNotExist()
            }
        } finally {
            db.close()
            dir.toFile().deleteRecursively()
        }
    }
}
