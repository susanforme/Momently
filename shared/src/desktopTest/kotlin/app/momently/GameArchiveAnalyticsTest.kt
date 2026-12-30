package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import app.momently.media.*
import kotlinx.datetime.LocalDate
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class GameArchiveAnalyticsTest {
    @Test fun desktopTrendAndCalendarUseDatedSessions() = exercise(1050, 870)
    @Test fun phoneTrendAndCalendarUseDatedSessions() = exercise(390, 844)

    private fun exercise(width: Int, height: Int) = runDesktopComposeUiTest(width, height) {
        val today = LocalDate(2025, 1, 1)
        val game = Game("a", GameDraft("Fields", "PC"), listOf(GameSession("a1", today, 90)))
        val second = Game("b", GameDraft("Fields", "Switch"), listOf(GameSession("b1", LocalDate(2024, 12, 31), 30)))
        val empty = Game("c", GameDraft("Fields", "Epic"), emptyList())
        val relations = listOf(second, empty).map { GameRelation(it.id, game.id, GameRelationType.OTHER_PLATFORM) }
        val archive = gameArchive(game, listOf(game, second, empty), relations, today)
        setContent {
            CompositionLocalProvider(LocalShellCompact provides (width < 840)) {
                MomentlyTheme {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
                        GameArchiveAnalytics(archive)
                    }
                }
            }
        }
        fun node(tag: String) = onNodeWithTag("gameAnalysis$tag")
        node("Average").assertTextContains("1.0", substring = true)
        node("Platform-0").assertTextContains("75%", substring = true)
        node("Platform-1").assertTextContains("25%", substring = true)
        node("Platform-2").assertTextContains("—", substring = true).assert(!hasText("%", substring = true))
        node("Month").assertIsSelected()
        node("Bucket-4").performScrollTo().performClick()
        node("Range").assertTextContains("2024-12-01", substring = true)
        node("Week").performScrollTo().performClick()
        node("Week").assertIsSelected()
        node("Range").assertTextContains("2024-12-30", substring = true)
        node("All").performClick()
        node("All").assertIsSelected()
        if (width >= 840) {
            node("Day-2024-12-30").performScrollTo().performMouseInput { moveTo(center) }
            node("Date").assertTextContains("2024-12-30", substring = true)
        }
        node("Day-2024-12-31").performScrollTo().performClick()
        node("Date").assertTextContains("2024-12-31", substring = true).assertTextContains("30", substring = true)
    }
}
