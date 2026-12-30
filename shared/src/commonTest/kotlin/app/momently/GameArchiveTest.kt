package app.momently

import app.momently.media.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.*

class GameArchiveTest {
    private val today = LocalDate(2025, 1, 3)

    private fun variant(id: String, platform: String, minutes: Int = 0): Game {
        val logs = if (minutes > 0) listOf(GameSession("log-$id", today, minutes)) else emptyList()
        return Game(id, GameDraft("Tides", platform, edition = id), logs)
    }

    private fun steam(account: String, minutes: Long?, updated: Long = 1L) =
        GameHolding(StoreGame(GameStore.STEAM, account, "101", "Tides", minutes), updated)

    @Test
    fun linkedEditionsShareOnePlatformButKeepTheirOwnSessions() {
        val base = variant("base", " Switch ", 10)
        val edition = variant("deluxe", "NS", 35)
        val pc = variant("pc", "PC", 60)
        val games = listOf(pc, edition, base)
        val links = listOf(
            GameRelation(edition.id, base.id, GameRelationType.EDITION_OF),
            GameRelation(pc.id, edition.id, GameRelationType.OTHER_PLATFORM),
            GameRelation(base.id, pc.id, GameRelationType.OTHER_PLATFORM),
        )
        val archive = gameArchive(base, games, links, today)
        assertEquals(base.id, archive.games.first().id)
        assertEquals(2, archive.platformCount)
        assertEquals(listOf("PC", "Nintendo Switch"), archive.platforms.map { it.name })
        val console = archive.platforms.last()
        assertEquals(setOf("base", "deluxe"), console.games.map { it.id }.toSet())
        assertEquals(45L, console.minutes)
        assertEquals(3, archive.sessions.size)
        assertEquals(105L, archive.totalMinutes)
    }

    @Test
    fun newestStoreSnapshotPerAccountExcludesOverlappingNotesAndPriorTime() {
        val base = variant("base", "PC", 15).copy(
            details = GameDraft("Tides", "PC", priorMinutes = 200),
            holdings = listOf(steam("first", 500), steam("second", 70)),
        )
        val other = variant("copy", "Deck", 30).copy(holdings = listOf(steam("first", 550, 2)))
        val links = listOf(GameRelation(other.id, base.id, GameRelationType.EDITION_OF))
        val archive = gameArchive(base, listOf(base, other), links, today)
        val platform = archive.platforms.single()
        assertEquals("Steam", platform.name)
        assertEquals(2, platform.holdings.size)
        assertEquals(620L, platform.minutes)
        assertEquals(620L, archive.totalMinutes)
        assertEquals(2, archive.sessions.size)
        assertEquals(45L, archive.monthMinutes)
    }

    @Test
    fun missingStoreCounterUsesLocalTimeWhileExplicitZeroIsKnown() {
        val copy = variant("base", "PC", 25)
        fun archive(counter: Long?): GameArchive {
            val game = copy.copy(holdings = listOf(steam("account", counter)))
            return gameArchive(game, listOf(game), emptyList(), today)
        }
        assertEquals(25L, archive(null).totalMinutes)
        assertEquals(0L, archive(0L).totalMinutes)
        assertEquals(25L, archive(0L).monthMinutes)
    }

    @Test
    fun thisMonthFiltersByYearAndDateAndOrdersSessionsByRecency() {
        val item = variant("base", "PC").copy(sessions = listOf(
            GameSession("last-january", LocalDate(2024, 1, 3), 90),
            GameSession("same-month", LocalDate(2025, 1, 1), 25),
            GameSession("last-year", LocalDate(2024, 12, 31), 40),
            GameSession("today", today, 35),
        ))
        val archive = gameArchive(item, listOf(item), emptyList(), today)
        assertEquals(60L, archive.monthMinutes)
        assertEquals(50L, archive.monthlyChange)
        assertEquals(190L, archive.totalMinutes)
        assertEquals(today, archive.lastPlayed)
        assertEquals(listOf("today", "same-month", "last-year", "last-january"), archive.sessions.map { it.id })
    }

    @Test
    fun remakesDlcAndInactiveLinksCannotSupplySessionsToAnUnplayedTitle() {
        val base = variant("base", "Epic")
        val games = listOf(base, variant("dlc", "Epic", 50), variant("remake", "PC", 40), variant("other", "PC", 60))
        val links = listOf(
            GameRelation("dlc", "base", GameRelationType.DLC_OF),
            GameRelation("remake", "base", GameRelationType.REMAKE_OF),
            GameRelation("other", "hidden", GameRelationType.EDITION_OF),
            GameRelation("hidden", "base", GameRelationType.OTHER_PLATFORM),
        )
        val archive = gameArchive(base, games, links, today)
        assertEquals(listOf(base), archive.games)
        assertEquals("Epic Games", archive.platforms.single().name)
        assertEquals(0L, archive.totalMinutes)
        assertEquals(0L, archive.monthMinutes)
        assertTrue(archive.sessions.isEmpty())
        assertNull(archive.lastPlayed)
    }

    @Test
    fun latestPlayTimeUsesTheLatestClockOnTheSameDayAndLeavesMissingTimesUndated() {
        val game = variant("one", "Switch").copy(sessions = listOf(
            GameSession("unknown", today, 60),
            GameSession("morning", today, 5, startedAt = LocalTime(8, 30)),
            GameSession("evening", today, 10, startedAt = LocalTime(20, 15)),
        ))
        val archive = gameArchive(listOf(game), today)
        assertEquals(listOf("evening", "morning", "unknown"), archive.sessions.map { it.id })
        assertEquals("01-03 20:15", archive.latestSession?.dateLabel(short = true))
        assertEquals("2025-01-03", archive.sessions.last().dateLabel())
        assertNull(archive.monthlyChange)
    }

    @Test
    fun aMissingPlatformDoesNotInflateThePlatformCount() {
        val item = variant("base", "", 30)
        val archive = gameArchive(item, listOf(item), emptyList(), today)
        assertEquals(0, archive.platformCount)
        assertEquals("", archive.platforms.single().name)
        assertEquals(30L, archive.totalMinutes)
    }
}
