package app.momently

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.openAllActivityDetails() {
    waitUntil(conditionDescription = "stats navigation", timeoutMillis = 10_000) {
        onAllNodesWithTag("libraryStats").fetchSemanticsNodes().isNotEmpty()
    }
    onNodeWithTag("libraryStats").performClick()
    waitUntil(conditionDescription = "overview periods", timeoutMillis = 10_000) {
        onAllNodesWithTag("overviewAll").fetchSemanticsNodes().isNotEmpty()
    }
    onNodeWithTag("overviewBack").assertDoesNotExist()
    onNodeWithTag("overviewAll").performClick()
    // The dashboard derives its selected period from the asynchronously refreshed activity feed.
    waitUntil(conditionDescription = "all activity loaded", timeoutMillis = 10_000) {
        onAllNodes(hasTestTag("overviewAll") and isSelected()).fetchSemanticsNodes().isNotEmpty()
    }
    onNodeWithTag("overviewHero").performClick()
}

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
                openAllActivityDetails()
                await("logStats").performClick()
                await("statsTime").assertTextContains("1.4", substring = true)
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

    @Test
    fun movieTimelineShowsEachCutAndRefreshesWhenCatalogRuntimeIsUnlinked() {
        val folder = Files.createTempDirectory("movie-timeline")
        val library = openMediaLibrary(folder.resolve("library.db"))
        try {
            val day = LocalDate(2025, 1, 8)
            val movie = runBlocking {
                val id = library.movies.addMovie("Inland", null, null, WatchDraft(day),
                    MetadataCandidate(ProviderId.TMDB, "52", "Inland", "", "en-US", "https://www.themoviedb.org/movie/52",
                        screen = ScreenInfo(minutes = 100, complete = true)))
                val cut = library.movies.saveEdition(id, null, EditionDraft("Extended", 144))
                library.movies.addEditionWatch(id, cut, WatchDraft(day))
                library.movies.entries.first().single()
            }
            val catalog = movie.watches.single { it.editionId == null }.id
            val extended = movie.watches.single { it.editionId != null }.id
            runDesktopComposeUiTest(1280, 920) {
                setContent { App(library, NoDocuments) }
                fun node(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                openAllActivityDetails()
                node("logStats").performClick()
                node("logFilter-MOVIE").performClick()
                node("statsTime").assertTextContains("4.1", substring = true)
                node("statsTotal").assertTextContains("2", substring = true)
                node("logDay-$day").assertExists()
                node("activity-film-$catalog").assertTextContains("40", substring = true)
                node("activity-film-$extended").assertTextContains("Extended", substring = true)
                    .assertTextContains("24", substring = true)
                node("removeActivity-$extended").performClick()
                node("cancelActivityRemoval").performClick()
                runBlocking { library.enrichment.unlink(MediaRef(MediaKind.MOVIE, movie.id), ProviderId.TMDB) }
                waitUntil(timeoutMillis = 10_000) {
                    onAllNodes(hasTestTag("statsTime") and hasText("2.4", substring = true)).fetchSemanticsNodes().isNotEmpty()
                }
                node("activity-film-$catalog").assert(!hasText("40", substring = true))
                node("activity-film-$extended").assertTextContains("24", substring = true)
                node("statsTotal").assertTextContains("2", substring = true)
            }
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }
}
