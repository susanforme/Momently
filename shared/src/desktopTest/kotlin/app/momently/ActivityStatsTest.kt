package app.momently

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlin.time.Clock
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.*

@OptIn(ExperimentalTestApi::class)
class ActivityStatsTest {
    private val today = Clock.System.todayIn(TimeZone.currentSystemDefault())

    private fun libraryTest(block: (MediaLibrary) -> Unit) {
        val directory = Files.createTempDirectory("activity-dashboard")
        val library = openMediaLibrary(directory.resolve("test.db"))
        try {
            block(library)
        } finally {
            library.close()
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun catalogRuntimeYieldsToEditionAndUnlinkRemovesOnlyTheEstimate() = libraryTest { db ->
        runBlocking {
            val movie = db.movies.addMovie("At sea", null, 18, WatchDraft(today),
                MetadataCandidate(ProviderId.TMDB, "42", "At sea", "", "en-US", "https://www.themoviedb.org/movie/42",
                    screen = ScreenInfo(minutes = 100, complete = true)))
            val cut = db.movies.saveEdition(movie, null, EditionDraft("Extended", 144))
            db.movies.addEditionWatch(movie, cut, WatchDraft(today))
            val game = db.games.saveGame(null, GameDraft("Journey", priorMinutes = 77))
            db.games.logSession(game, today, 56)
            val song = db.music.addSong(SongDraft("Wave", "Island"))
            db.music.logListen(song, today, "")
            suspend fun dashboard() = dashboardData(db.eventDays().first().single(),
                db.enrichment.screenRuntimes.first(), currentStatsMonth(), today)
            val data = dashboard()
            assertEquals(300L, data.total)
            assertEquals(1, data.unknownCount)
            assertEquals(1, data.summary.totals.films)
            assertEquals(2, data.summary.totals.screenings)
            assertEquals(4, data.count)
            assertEquals(1, data.summary.totals.songs)
            db.enrichment.unlink(MediaRef(MediaKind.MOVIE, movie), ProviderId.TMDB)
            assertEquals(200L, dashboard().total)
            assertEquals(2, dashboard().unknownCount)
        }
    }

    @Test
    fun comparesAdjacentWeeksAcrossNewYearAndSeparatesUndatedEntries() {
        val monday = LocalDate(2024, 12, 30)
        val hit = MediaHit(MediaKind.GAME, "game", "Hill", "PC", favorite = true)
        val groups = listOf(
            ActivityEntry("b", LocalDate(2025, 1, 1), hit, 25),
            ActivityEntry("a", monday, hit, 5),
            ActivityEntry("old", monday.minus(1, DateTimeUnit.DAY), hit, 20),
            ActivityEntry("unknown", null, hit, 80),
        ).groupBy { it.date }.entries.toList()
        val ledger = ActivityLedger(groups, emptyList())
        val week = dashboardData(ledger, emptyMap(), monday.periodFor(StatsSpan.Week), monday)
        assertEquals(30L, week.total)
        assertEquals(50L, week.comparison)
        assertEquals(2, week.favorites.single().count)
        assertTrue(week.hasUndated)
        val all = dashboardData(ledger, emptyMap(), ActivityPeriod(), monday.plus(3, DateTimeUnit.DAY))
        assertEquals(130L, all.total)
        assertEquals(50L, all.months.sumOf { it.minutes })
        assertEquals(80L, dashboardData(ledger, emptyMap(), ActivityPeriod(undated = true), monday).total)
    }

    @Test fun wideDashboardDrillsDownFromRecords() = dashboardFlow(1366, 920)
    @Test fun compactDashboardReturnsFromFilteredTimeline() = dashboardFlow(390, 844)

    private fun dashboardFlow(width: Int, height: Int) = libraryTest { db ->
        val game = runBlocking {
            val game = db.games.saveGame(null, GameDraft("Lake", "Switch", favorite = true))
            db.games.logSession(game, today, 120)
            db.movies.addMovie("Crossing", null, null, WatchDraft(today))
            game
        }
        runDesktopComposeUiTest(width, height) {
            setContent { App(db, NoDocuments) }
            fun node(tag: String): SemanticsNodeInteraction {
                waitUntil(conditionDescription = tag, timeoutMillis = 12_000) {
                    onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                }
                return onNodeWithTag(tag)
            }
            if (width < 840) node("libraryStats").performClick() else {
                node("libraryRecords").performClick()
                node("activityDashboard").performClick()
            }
            node("overviewHero").assertTextContains("2.0", substring = true)
            node("overviewDistribution")
            if (width >= 840) node("overviewCalendar")
            node("overviewWeek").performClick()
            waitUntil(timeoutMillis = 10_000) {
                onAllNodes(hasTestTag("overviewWeek") and isSelected()).fetchSemanticsNodes().isNotEmpty()
            }
            node("overviewKind-GAME").performScrollTo().performClick()
            node("logFilter-GAME").assertIsOn()
            node("shellBack").performClick()
            node("overviewWeek").assertIsSelected()
            node("overviewRecent-GAME-$game").performScrollTo().performClick()
            node("statsResetWork")
            node("shellBack").performClick()
            node("overviewTrend")
        }
    }
}
