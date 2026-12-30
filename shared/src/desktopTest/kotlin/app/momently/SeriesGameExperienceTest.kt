package app.momently

import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlin.time.Clock
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn

@OptIn(ExperimentalTestApi::class)
class SeriesGameExperienceTest {
    private fun ComposeUiTest.node(tag: String): SemanticsNodeInteraction {
        waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
            onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
        return onNodeWithTag(tag)
    }

    private fun ComposeUiTest.save() {
        node("saveEntry").assertIsEnabled().performScrollTo().performClick()
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("saveEntry").fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun episodeSuggestionRespectsSelectionProgressAndMissingNumbers() {
        val empty = SeriesEntry("show", SeriesDraft("Show"), emptyList())
        assertEquals(1 to 1, suggestedEpisode(empty))
        val special = SeriesSeason("extras", 0, listOf(SeriesEpisode("s", 1, 0, emptyList())))
        val regular = SeriesSeason("season", 1, listOf(SeriesEpisode("e", 3, 9, emptyList())), expectedEpisodes = 4)
        val show = empty.copy(seasons = listOf(special, regular))
        assertEquals(1 to 3, suggestedEpisode(show))
        assertEquals(0 to 1, suggestedEpisode(show, 0))
        val later = regular.copy(number = 2)
        val gap = regular.copy(episodes = emptyList())
        val resuming = show.copy(seasons = listOf(gap, later))
        assertEquals(2 to 3, suggestedEpisode(resuming))
        assertEquals(1 to 1, suggestedEpisode(resuming, 1))
        val played = regular.copy(episodes = listOf(regular.episodes.single().copy(progressMinutes = 0, seenWithoutHistory = true)))
        assertEquals(1 to 1, suggestedEpisode(show.copy(seasons = listOf(played))))
    }

    @Test
    fun repeatedGameSessionsAddMinutesAndOnlyExplicitRecordsCount() {
        val dir = Files.createTempDirectory("play-log")
        val db = openMediaLibrary(dir.resolve("media.db"))
        val day = Clock.System.todayIn(TimeZone.currentSystemDefault())
        try {
            val id = runBlocking { db.games.saveGame(null, GameDraft("Lake", priorMinutes = 80, startedOn = day)) }
            runComposeUiTest {
                setContent { App(db, NoDocuments) }
                node("categoryGames").performClick()
                node("entry-$id").performClick()
                node("gameLog")
                onNodeWithTag("gameSessionEdit").assertDoesNotExist()
                for ((index, amount) in listOf("15", "24").withIndex()) {
                    node("gameLog").performScrollTo().performClick()
                    node("gameDay").assertTextContains(day.toString())
                    node("gameDuration").performTextReplacement("0")
                    node("saveEntry").assertIsNotEnabled()
                    node("gameDuration").performTextReplacement(amount)
                    save()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("gameSessionEdit").fetchSemanticsNodes().size == index + 1
                    }
                }
                node("gameHistory").performScrollTo().performClick()
                onNodeWithTag("gameSessionEdit").assertDoesNotExist()
                node("gameHistory").performClick()
                onAllNodesWithTag("gameSessionEdit").assertCountEquals(2)
            }
            val game = runBlocking { db.games.games.first().single() }
            assertEquals(119L, game.totalMinutes)
            assertEquals(setOf(15, 24), game.sessions.map { it.minutes }.toSet())
            assertEquals(2, game.sessions.distinctBy { it.id }.size)
            assertTrue(game.sessions.all { it.date == day && it.note.isEmpty() })
        } finally {
            db.close()
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun importedLifetimeMinutesStaySeparateFromLocalHistory() {
        val dir = Files.createTempDirectory("play-import")
        val db = openMediaLibrary(dir.resolve("media.db"))
        try {
            val id = runBlocking {
                val store = StoreGame(GameStore.EPIC, "local", "demo:lake", "Lake", minutes = 720)
                db.games.confirmStoreGames(db.games.previewStoreGames(listOf(store))).single()
            }
            runComposeUiTest {
                setContent { App(db, NoDocuments) }
                node("categoryGames").performClick()
                node("entry-$id").performClick()
                node("gameHistory").assertTextContains("0")
                node("groupMinutes").assertTextContains("12", substring = true)
                onNodeWithTag("gameSessionEdit").assertDoesNotExist()
                node("gameLog").performScrollTo().performClick()
                node("gameDuration").performTextReplacement("20")
                save()
                node("gameSessionEdit")
                node("gameHistory").assertTextContains("1")
                node("groupMinutes").assertTextContains("12", substring = true)
            }
            val game = runBlocking { db.games.games.first().single() }
            assertEquals(720L, game.totalMinutes)
            assertEquals(20, game.sessions.single().minutes)
        } finally {
            db.close()
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun progressCreatesNoHistoryAndRewatchKeepsTwoIndependentEvents() {
        val dir = Files.createTempDirectory("episode-log")
        val db = openMediaLibrary(dir.resolve("media.db"))
        val day = Clock.System.todayIn(TimeZone.currentSystemDefault())
        try {
            val id = runBlocking { db.series.addSeries(SeriesDraft("Highland")) }
            fun episode() = runBlocking { db.series.entries.first().single().seasons.single().episodes.single() }
            runDesktopComposeUiTest(1152, 840) {
                setContent { App(db, NoDocuments) }
                node("categorySeries").performClick()
                node("entry-$id").performClick()
                node("seriesTabEpisodes").assertIsSelected()
                node("seriesLog").performScrollTo().performClick()
                node("seriesProgress").performScrollTo().performClick()
                node("seriesPosition").performTextReplacement("72")
                save()
                node("seriesNext")
                node("seriesCurrentProgress").assertTextContains("12", substring = true)
                assertEquals(72, episode().progressMinutes)
                assertTrue(episode().watches.isEmpty())
                onNodeWithTag("episodeWatchEdit").assertDoesNotExist()
                node("seriesNext").performScrollTo().performClick()
                node("seriesDate").assertTextContains(day.toString())
                save()
                node("seriesTabHistory").performScrollTo().performClick()
                node("episodeWatchEdit")
                node("seriesTabEpisodes").performScrollTo().performClick()
                onNodeWithTag("seriesCurrentProgress").assertDoesNotExist()
                assertEquals(0, episode().progressMinutes)
                node("seriesRecord-1-1").performScrollTo().performClick()
                node("seriesEpisode").assertTextContains("1")
                node("episodeWatchNote").performScrollTo().performTextInput("Again")
                save()
                node("seriesTabHistory").performScrollTo().performClick()
                waitUntil(timeoutMillis = 10_000) {
                    onAllNodesWithTag("episodeWatchEdit").fetchSemanticsNodes().size == 2
                }
                node("seriesHistory").performScrollTo().performClick()
                onNodeWithTag("episodeWatchEdit").assertDoesNotExist()
                node("seriesTabHistory").assertIsSelected()
                node("seriesHistory").performClick()
                onAllNodesWithTag("episodeWatchEdit").assertCountEquals(2)
                node("seriesTabProfile").performScrollTo().performClick()
                node("seriesPersonalRating").assertExists()
                node("seriesEditNotes").performScrollTo().performClick()
                node("seriesTitle").assertTextContains("Highland")
                node("cancelEntry").performScrollTo().performClick()
                node("seriesTabEpisodes").performScrollTo().performClick()
                node("seriesRecord-1-1").assertExists()
            }
            val watches = episode().watches
            assertEquals(2, watches.distinctBy { it.id }.size)
            assertEquals(setOf("", "Again"), watches.map { it.note }.toSet())
            assertTrue(watches.all { it.date == day })
            assertEquals(1, runBlocking { db.series.entries.first().single().watchedCount })
        } finally {
            db.close()
            dir.toFile().deleteRecursively()
        }
    }
}
