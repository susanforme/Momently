package app.momently

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

@OptIn(ExperimentalTestApi::class)
class ActivityOverviewTest {
    @Test
    fun countsEachEventAndDoesNotAssignDatesOrMergeNames() {
        val game = MediaHit(MediaKind.GAME, "base", "Fog", "One")
        val other = MediaHit(MediaKind.GAME, "remake", "Fog", "Two")
        val film = MediaHit(MediaKind.MOVIE, "base", "Fog", "")
        val groups = listOf(
            ActivityEntry("1", LocalDate(2024, 1, 31), game, 50),
            ActivityEntry("2", LocalDate(2025, 1, 31), game, 10),
            ActivityEntry("3", LocalDate(2025, 1, 31), game, 25),
            ActivityEntry("4", LocalDate(2025, 2, 1), other, 80),
            ActivityEntry("5", null, film),
        ).groupBy { it.date }.entries.toList()
        val all = activitySummary(groups, ActivityPeriod())
        assertEquals(listOf(2025, 2024), all.years)
        assertEquals(165L, all.minutes)
        assertEquals(game to 3, all.top.first())
        assertEquals(3, all.top.size)
        assertEquals(1, all.undated)
        val month = activitySummary(groups, ActivityPeriod(2025, 1))
        assertEquals(35L, month.minutes)
        assertEquals(mapOf(MediaKind.GAME to 2), month.counts)
        assertEquals(listOf(2, 1) + List(10) { 0 }, month.months)
        val unknown = activitySummary(groups, ActivityPeriod(undated = true))
        assertEquals(mapOf(MediaKind.MOVIE to 1), unknown.counts)
        assertNull(unknown.chartYear)
        assertEquals(0L, unknown.minutes)
    }

    @Test
    fun filtersRealTimelineWithoutUsingPriorMinutesOrUndatedEvents() {
        val directory = Files.createTempDirectory("momently-stats")
        val library = openMediaLibrary(directory.resolve("activity.db"))
        try {
            runBlocking {
                val id = library.games.saveGame(null, GameDraft("Dawn", priorMinutes = 999))
                library.games.logSession(id, LocalDate(2025, 1, 1), 37)
                library.games.logSession(id, LocalDate(2025, 2, 1), 48)
                library.movies.addMovie("Arrivals", 2022, null, WatchDraft(null))
            }
            runComposeUiTest {
                setContent { Box(Modifier.width(390.dp)) { App(library, NoDocuments) } }
                fun await(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                await("libraryRecords").performClick()
                await("logStats").performClick()
                await("statsTime").assertTextContains("85", substring = true)
                await("statsYear").performClick()
                await("statsYear-2025").performClick()
                await("statsMonth").performClick()
                await("statsMonth-1").performClick()
                await("statsTime").assertTextContains("37", substring = true)
                onNodeWithTag("logDay-2025-01-01").assertExists()
                onNodeWithTag("logDay-2025-02-01").assertDoesNotExist()
                await("statsExpand").performClick()
                await("statsChart").assertExists()
                await("statsTop-0").assertTextContains("Dawn", substring = true)
                await("statsYear").performClick()
                await("statsYear-undated").performClick()
                await("statsTop-0").assertTextContains("Arrivals", substring = true)
                onNodeWithTag("statsChart").assertDoesNotExist()
            }
        } finally {
            library.close()
            directory.toFile().deleteRecursively()
        }
    }
}
