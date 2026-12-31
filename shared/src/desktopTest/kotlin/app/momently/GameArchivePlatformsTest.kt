package app.momently

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.momently.media.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.datetime.LocalDate

@OptIn(ExperimentalTestApi::class)
class GameArchivePlatformsTest {
    private val day = LocalDate(2026, 1, 24)
    private val standard = Game("one", GameDraft("Lake", "Switch", "Standard"),
        listOf(GameSession("first", day, 90)))
    private val gold = Game("two", GameDraft("Lake", "Nintendo Switch", "Gold"),
        listOf(GameSession("second", day, 60)))
    private val computer = Game("three", GameDraft("Lake", "Windows"), listOf(GameSession("third", day, 13)),
        listOf(
            GameHolding(StoreGame(GameStore.STEAM, "account-2811", "10", "Lake", 60), 1000),
            GameHolding(StoreGame(GameStore.STEAM, "account-0075", "10", "Lake", 120), 2000),
        ))
    private val archive = gameArchive(standard, listOf(standard, gold, computer), listOf(
        GameRelation("one", "two", GameRelationType.EDITION_OF),
        GameRelation("one", "three", GameRelationType.OTHER_PLATFORM),
    ), day)

    @Test
    fun desktopGroupsEditionsAndFiltersSessions() = exercise(1000)

    @Test
    fun phoneGroupsEditionsAndFiltersSessions() = exercise(390)

    private fun exercise(width: Int) = runDesktopComposeUiTest(width, 820) {
        var action = ""
        setContent {
            CompositionLocalProvider(LocalShellCompact provides (width < 840)) {
                MomentlyTheme {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        GameArchivePlatforms(archive, standard, { action = "log-" + it.id }, { action = "edit-" + it.id },
                            { game, session -> action = "update-" + game.id + "-" + session.id },
                            { game, session -> action = "remove-" + game.id + "-" + session.id },
                            { action = "manage" }, { action = "links-" + it.id })
                    }
                }
            }
        }
        fun click(tag: String) = onNodeWithTag(tag).performScrollTo().performClick()
        onNodeWithTag("gamePlatform-Steam").assertTextContains("3.0", substring = true)
        onNodeWithText("AppID", substring = true, useUnmergedTree = true).assertDoesNotExist()
        onNodeWithText("…2811", substring = true, useUnmergedTree = true).assertExists()
        onNodeWithText("…0075", substring = true, useUnmergedTree = true).assertExists()
        onNodeWithText("account-", substring = true, useUnmergedTree = true).assertDoesNotExist()
        onNodeWithTag("gamePlatform-Nintendo Switch").assertTextContains("2.5", substring = true)
        onNodeWithText("Standard", useUnmergedTree = true).assertExists()
        onNodeWithText("Gold", useUnmergedTree = true).assertExists()
        onNodeWithTag("gameHistory").assertTextContains("3")
        click("gamePlatform-Nintendo Switch")
        onNodeWithTag("gameHistory").assertTextContains("2")
        onNodeWithTag("gameSession-third").assertDoesNotExist()
        click("gameSessionAdd")
        onNodeWithTag("gameSessionAdd-two").performClick()
        runOnIdle { assertEquals("log-two", action) }
        click("gameSessionRemove-second")
        runOnIdle { assertEquals("remove-two-second", action) }
        click("gamePlatform-Steam")
        onNodeWithTag("gameHistory").assertTextContains("1")
        click("gameSessionEdit")
        runOnIdle { assertEquals("update-three-third", action) }
        click("gamePlatformClear")
        onNodeWithTag("gameHistory").assertTextContains("3")
        click("gamePlatformMenu-two")
        onNodeWithTag("gamePlatformEdit-two").performClick()
        runOnIdle { assertEquals("edit-two", action) }
        click("gamePlatformMenu-two")
        onNodeWithTag("gamePlatformManage").performClick()
        runOnIdle { assertEquals("links-two", action) }
        click("gamePlatformAdd")
        runOnIdle { assertEquals("manage", action) }
    }
}
