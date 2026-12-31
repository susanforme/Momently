package app.momently

import app.momently.media.*
import kotlinx.datetime.LocalDate
import kotlin.test.*

class ActivityPeriodTest {
    @Test fun switchDaysFeedCalendarAndTimelineWithoutTurningTotalsIntoSessions() {
        val today = LocalDate(2026, 3, 2)
        val prior = LocalDate(2026, 2, 28)
        val game = Game("switch", GameDraft("Sample", "Nintendo Switch"),
            listOf(GameSession("session", today, 35, "Note")), consoleMinutes = 120L,
            consoleDays = mapOf(prior to 30L, today to 90L))
        val archive = gameArchive(listOf(game), today)
        assertEquals(120L, archive.totalMinutes)
        assertEquals(90L, archive.monthMinutes)
        assertEquals(200L, archive.monthlyChange)
        assertEquals(game.consoleDays, archive.sessionStats().days)
        assertNull(archive.sessionStats().averageMinutes)
        val source = PlatformActivity(game.id, game.details.platform, listOf(
            PlatformInterval("a", prior, 30), PlatformInterval("b", today, 90)))
        val ledger = gameLedger(listOf(game), emptyList(), listOf(source))
        assertEquals(120, ledger.entries.sumOf { it.minutes ?: 0 })
        assertEquals("Note", ledger.entries.single { !it.external }.note)
    }

    @Test
    fun isoYearOwnsFullMondayToSundayAcrossCalendarYears() {
        val week = IsoWeek(2020, 53)
        assertEquals(LocalDate(2020, 12, 28), week.monday)
        assertEquals(week, LocalDate(2021, 1, 3).isoWeek())
        assertEquals(IsoWeek(2021, 1), LocalDate(2021, 1, 4).isoWeek())
        assertEquals(IsoWeek(2025, 1), LocalDate(2024, 12, 30).isoWeek())
        val selected = ActivityPeriod(2021, week = week)
        assertTrue(selected.includes(week.monday))
        assertTrue(selected.includes(LocalDate(2021, 1, 3)))
        assertFalse(selected.includes(null))
        assertFalse(selected.includes(LocalDate(2021, 1, 4)))
        assertFalse(ActivityPeriod(2021).includes(week.monday))
    }

    @Test
    fun distinctUnitsAndEventsAreCountedSeparately() {
        fun hit(kind: MediaKind, id: String) = MediaHit(kind, id, "Same name", "")
        val film = hit(MediaKind.MOVIE, "movie")
        val episode = hit(MediaKind.SERIES, "series")
        val album = hit(MediaKind.MUSIC, "album:a")
        val song = hit(MediaKind.MUSIC, "song")
        val rows = listOf(
            ActivityEntry("1", null, film), ActivityEntry("2", null, film.copy(subtitle = "Extended")),
            ActivityEntry("3", null, episode, episodeId = "a"), ActivityEntry("4", null, episode, episodeId = "b"),
            ActivityEntry("5", null, episode, episodeId = "b"), ActivityEntry("6", null, album, album = true),
            ActivityEntry("7", null, song), ActivityEntry("8", null, song),
        )
        val summary = activitySummary(rows.groupBy { it.date }.entries.toList(), ActivityPeriod(undated = true))
        assertEquals(ActivityTotals(1, 2, 2, 1, 1, 1, 1, 2), summary.totals)
        assertEquals(8, summary.undated)
        assertEquals(4, summary.works.size)
    }

    @Test
    fun workAndPlatformDrillDownExcludeLifetimeAndInactiveIds() {
        val monday = LocalDate(2024, 12, 30)
        val games = listOf(
            Game("a", GameDraft("Fog", "PC", priorMinutes = 27), listOf(GameSession("a1", monday, 5))),
            Game("b", GameDraft("Fog", "Switch"), emptyList()),
            Game("c", GameDraft("Fog", "PC"), listOf(GameSession("c1", monday, 20))),
        )
        val links = listOf(GameRelation("a", "b", GameRelationType.OTHER_PLATFORM), GameRelation("c", "a", GameRelationType.REMAKE_OF))
        val sources = listOf(
            PlatformActivity("b", "Switch", listOf(PlatformInterval("s1", LocalDate(2025, 1, 2), 14)), 999L),
            PlatformActivity("inactive", "PS", listOf(PlatformInterval("s2", monday, 500)), 1000L),
            PlatformActivity("a", "Xbox", emptyList(), 888L),
        )
        val ledger = gameLedger(games, links, sources)
        val groups = ledger.entries.groupBy { it.date }.entries.toList()
        val all = activitySummary(groups, ActivityPeriod(), baselines = ledger.baselines)
        assertEquals(39L, all.minutes)
        assertEquals(2, all.top.size)
        assertEquals(27L, all.platforms.first { it.platform == "PC" }.prior)
        assertEquals(888L, all.platforms.first { it.platform == "Xbox" }.lifetime)
        val period = ActivityPeriod(2025, week = monday.isoWeek())
        val work = ActivityFilter(MediaRef(MediaKind.GAME, "a"))
        val weekly = activitySummary(groups, period, work, ledger.baselines)
        assertEquals(19L, weekly.minutes)
        assertEquals(2, weekly.platforms.size)
        assertTrue(weekly.platforms.all { it.prior == 0L && it.lifetime == null })
        val selected = activitySummary(groups, period, work.copy(platform = "Switch"))
        assertEquals("s1", selected.days.single().value.single().id)
        assertEquals(14L, selected.minutes)
    }

    @Test
    fun scopedDurationsUseTheWatchedCutThenValidRuntimeAndOnlyCountUnknowns() {
        val day = LocalDate(2025, 3, 2)
        val film = MediaHit(MediaKind.MOVIE, "id", "Reef", "")
        val series = MediaHit(MediaKind.SERIES, "id", "Reef", "S1E1")
        val song = MediaHit(MediaKind.MUSIC, "id", "Reef", "")
        val rows = listOf(
            ActivityEntry("cut", day, film, edition = "Extended", runtime = 123),
            ActivityEntry("first", day, film),
            ActivityEntry("second", day, film, edition = "Unlisted"),
            ActivityEntry("episode", day, series),
            ActivityEntry("song", day, song),
            ActivityEntry("undated", null, film),
        )
        val groups = rows.groupBy { it.date }.entries.toList()
        val period = ActivityPeriod(2025, 3)
        val runtimes = mapOf(rows[0].ref to 100, rows[3].ref to 48)
        val summary = activitySummary(groups, period, runtimes = runtimes)
        assertEquals(371L, summary.totalMinutes)
        assertEquals(1, summary.unknownCount)
        assertEquals(48L, summary.durations[MediaKind.SERIES])
        assertEquals(3, summary.totals.screenings)
        val filmOnly = ActivityFilter(rows.first().ref)
        val scoped = activitySummary(groups, period, filmOnly, runtimes = runtimes)
        assertEquals(323L, scoped.totalMinutes)
        assertEquals(0, scoped.unknownCount)
        val missing = activitySummary(groups, period, filmOnly, runtimes = mapOf(rows.first().ref to 0))
        assertEquals(123L, missing.totalMinutes)
        assertEquals(2, missing.unknownCount)
        assertEquals(3, missing.totals.screenings)
    }
}
