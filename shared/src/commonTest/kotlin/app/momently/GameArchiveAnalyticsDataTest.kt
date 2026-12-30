package app.momently

import app.momently.media.*
import kotlinx.datetime.LocalDate
import kotlin.test.*

class GameArchiveAnalyticsDataTest {
    private val today = LocalDate(2025, 1, 1)
    private val game = Game("base", GameDraft("Fields", "PC"), listOf(
        GameSession("first", LocalDate(2024, 12, 29), 20),
        GameSession("second", LocalDate(2024, 12, 30), 30),
        GameSession("third", today, 40), GameSession("fourth", today, 21),
    ))

    private fun stats(item: Game) = gameArchive(item, listOf(item), emptyList(), today).sessionStats()

    @Test
    fun mondayAndMonthBoundariesSeparateRepeatedSessionsFromDaysPlayed() {
        val stats = stats(game)
        assertEquals(3, stats.days.size)
        assertEquals(61L, stats.days[today])
        assertEquals(28L, stats.averageMinutes)
        val weeks = stats.buckets(today, ArchiveTrend.Week)
        assertEquals(6, weeks.size)
        assertEquals(LocalDate(2024, 12, 30), weeks.last().start)
        assertEquals(today, weeks.last().end)
        assertEquals(listOf(20L, 91L), weeks.takeLast(2).map { it.minutes })
        assertEquals(listOf(0L, 0L, 0L, 0L, 50L, 61L), stats.buckets(today, ArchiveTrend.Month).map { it.minutes })
        assertEquals(listOf(50L, 61L), stats.buckets(today, ArchiveTrend.All).map { it.minutes })
    }

    @Test
    fun priorAndStoreCountersNeverProduceSessionsOrAnAverage() {
        val prior = game.copy(details = game.details.copy(priorMinutes = 500))
        val store = GameHolding(StoreGame(GameStore.STEAM, "test", "1", "Fields", 111L), 1L)
        for (item in listOf(prior, game.copy(holdings = listOf(store)))) {
            val stats = stats(item)
            assertFalse(stats.complete)
            assertNull(stats.averageMinutes)
            assertEquals(111L, stats.buckets(today, ArchiveTrend.Month).sumOf { it.minutes })
        }
        val empty = stats(prior.copy(sessions = emptyList()))
        assertNull(empty.averageMinutes)
        assertTrue(empty.days.isEmpty())
        assertTrue(empty.buckets(today, ArchiveTrend.Week).all { it.minutes == 0L })
    }

    @Test
    fun allTimeKeepsOldYearsWithoutAllocatingOneBarPerMonth() {
        val old = GameSession("old", LocalDate(1986, 12, 1), 90)
        val stats = stats(game.copy(sessions = game.sessions + old))
        val bars = stats.buckets(today, ArchiveTrend.All)
        assertTrue(bars.size <= 12)
        assertEquals(1986, bars.first().start.year)
        assertEquals(today, bars.last().end)
        assertEquals(201L, bars.sumOf { it.minutes })
        assertEquals(111L, stats.buckets(today, ArchiveTrend.Month).sumOf { it.minutes })
    }
}
