package app.momently.data

import app.momently.data.providers.epicGames
import kotlinx.serialization.json.*
import app.momently.media.*
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate

class GameHoldingsTest {
    private val steam = StoreGame(GameStore.STEAM, "76561198000000001", "42", "Rivers", 720)
    private val epic = StoreGame(GameStore.EPIC, "local", "namespace:item", "Rivers", 180)

    private fun libraryTest(check: suspend MediaLibrary.() -> Unit) = runTest {
        val dir = Files.createTempDirectory("momently-holdings")
        val path = dir.resolve("journal.db")
        try {
            val library = openMediaLibrary(path)
            val before = try {
                library.check()
                library.games.games.first()
            } finally { library.close() }
            val reopened = openMediaLibrary(path)
            try { assertEquals(before, reopened.games.games.first()) }
            finally { reopened.close() }
        } finally { dir.toFile().deleteRecursively() }
    }

    @Test
    fun confirmedStorePlaytimeSetsPlayingWithoutInventingSessions() = libraryTest {
        val zero = steam.copy(externalId = "43", minutes = 0)
        val unknown = steam.copy(externalId = "44", minutes = null)
        val batch = listOf(steam, zero, unknown, epic)
        val preview = games.previewStoreGames(batch)
        assertEquals(listOf(GameStatus.PLAYING, GameStatus.BACKLOG, GameStatus.BACKLOG, GameStatus.PLAYING),
            preview.map { it.item.initialStatus })
        assertTrue(games.games.first().isEmpty())
        val (playedId, zeroId, unknownId, epicId) = games.confirmStoreGames(preview)
        suspend fun matching(status: SearchStatus) = search("", SearchFilter(statuses = setOf(status)))
            .first().map { it.id }.toSet()
        assertEquals(setOf(playedId, epicId), matching(SearchStatus.GAME_PLAYING))
        assertEquals(setOf(zeroId, unknownId), matching(SearchStatus.GAME_BACKLOG))
        val idle = games.games.first().single { it.id == zeroId }
        games.saveGame(zeroId, idle.details.copy(notes = "Keep this"))
        val update = games.previewStoreGames(listOf(zero.copy(minutes = 1), unknown.copy(minutes = 25)))
        assertEquals(setOf(playedId, epicId), matching(SearchStatus.GAME_PLAYING))
        games.confirmStoreGames(update.take(1))
        assertEquals(setOf(playedId, zeroId, epicId), matching(SearchStatus.GAME_PLAYING))
        assertEquals(setOf(unknownId), matching(SearchStatus.GAME_BACKLOG))
        val records = games.games.first()
        assertEquals("Keep this", records.single { it.id == zeroId }.details.notes)
        assertTrue(records.all { it.sessions.isEmpty() && it.details.startedOn == null })
    }

    @Test
    fun customTitleSurvivesStoreUpdatesAndOriginalNamesStillMatch() = libraryTest {
        val id = games.confirmStoreGames(games.previewStoreGames(listOf(steam))).single()
        val original = games.games.first().single().details
        assertEquals(steam.title, original.displayTitle)
        assertFailsWith<IllegalArgumentException> { original.copy(customTitle = "Not\none line") }
        assertFailsWith<IllegalArgumentException> { original.copy(customTitle = "x".repeat(1025)) }
        games.saveGame(id, original.copy(customTitle = "  Riverboat  "))
        val refresh = steam.copy(title = "Revised edition", minutes = 750)
        assertEquals("Riverboat", games.previewStoreGames(listOf(refresh)).single().localTitle)
        assertEquals(id, games.confirmStoreGames(games.previewStoreGames(listOf(refresh))).single())
        val current = games.games.first().single()
        assertEquals(original.copy(customTitle = "Riverboat"), current.details)
        assertEquals(refresh, current.holdings.single().item)
        for (term in listOf(steam.title, refresh.title, "riverboat")) {
            assertTrue(current.matches(term))
            assertEquals("Riverboat", search(term).first().single().title)
        }
        assertEquals("Riverboat", management.entries.first().single().title)
        val json = backup.exportSelection(setOf(MediaRef(MediaKind.GAME, id)), false)
        assertFailsWith<IllegalArgumentException> { backup.preview(json.replace("Riverboat", "x".repeat(1025))) }
        val dir = Files.createTempDirectory("momently-game-title")
        val copy = openMediaLibrary(dir.resolve("copy.db"))
        try {
            copy.backup.restore(json)
            assertEquals(current, copy.games.games.first().single())
            copy.games.saveGame(id, current.details.copy(customTitle = "    "))
            assertEquals(original, copy.games.games.first().single().details)
            assertTrue(copy.search("Riverboat").first().isEmpty())
        } finally {
            copy.close()
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun manualStatusIncludingAResetToBacklogWinsOverLaterSteamSyncAndRestores() = libraryTest {
        val id = games.confirmStoreGames(games.previewStoreGames(listOf(steam))).single()
        var minutes = requireNotNull(steam.minutes)
        for (status in listOf(GameStatus.PAUSED, GameStatus.COMPLETED, GameStatus.DROPPED, GameStatus.BACKLOG)) {
            val draft = games.games.first().single().details.copy(status = status, notes = "Personal review", rating = 17)
            games.saveGame(id, draft)
            games.confirmStoreGames(games.previewStoreGames(listOf(steam.copy(minutes = ++minutes))))
            assertEquals(draft, games.games.first().single().details)
            assertEquals(status.name, backup.exportSpreadsheetRows().single().status)
        }
        val filter = SearchFilter(statuses = setOf(SearchStatus.GAME_BACKLOG))
        assertEquals(id, search("", filter).first().single().id)
        val dir = Files.createTempDirectory("momently-backlog-copy")
        val copy = openMediaLibrary(dir.resolve("copy.db"))
        try {
            copy.backup.restore(backup.exportJson())
            copy.games.confirmStoreGames(copy.games.previewStoreGames(listOf(steam.copy(minutes = ++minutes))))
            assertEquals(GameStatus.BACKLOG, copy.games.games.first().single().details.status)
            assertEquals(id, copy.search("", filter).first().single().id)
        } finally {
            copy.close()
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun olderConfirmedSteamCountersAreVisibleWithoutWritingOnRead() = runTest {
        val dir = Files.createTempDirectory("momently-old-steam")
        val path = dir.resolve("library.db")
        try {
            val first = openMediaLibrary(path)
            try {
                first.games.confirmStoreGames(first.games.previewStoreGames(listOf(steam)))
            } finally { first.close() }
            DriverManager.getConnection("jdbc:sqlite:$path").use { db ->
                db.createStatement().use { it.executeUpdate("UPDATE game_entry SET play_status = 'BACKLOG'") }
            }
            val reopened = openMediaLibrary(path)
            try {
                val game = reopened.games.games.first().single()
                assertEquals(GameStatus.PLAYING, game.details.status)
                val filter = SearchFilter(statuses = setOf(SearchStatus.GAME_PLAYING))
                assertEquals(game.id, reopened.search("", filter).first().single().id)
                assertEquals("PLAYING", reopened.backup.exportSpreadsheetRows().single().status)
                assertEquals(StoreAction.UNCHANGED, reopened.games.previewStoreGames(listOf(steam)).single().action)
            } finally { reopened.close() }
            DriverManager.getConnection("jdbc:sqlite:$path").use { db ->
                db.createStatement().use { statement ->
                    statement.executeQuery("SELECT play_status FROM game_entry").use { rows ->
                        assertTrue(rows.next())
                        assertEquals("BACKLOG", rows.getString(1))
                    }
                }
            }
        } finally { dir.toFile().deleteRecursively() }
    }

    @Test
    fun activityAndSpreadsheetsSeparateUnknownTotalsFromDatedSessions() = libraryTest {
        val (pc, other) = games.confirmStoreGames(games.previewStoreGames(listOf(steam, epic.copy(minutes = null))))
        games.logSession(pc, LocalDate(2024, 1, 1), 10)
        val activity = (games as PlatformActivitySource).platformActivity.first()
        assertEquals(720L, activity.single { it.gameId == pc }.lifetimeMinutes)
        assertNull(activity.single { it.gameId == other }.lifetimeMinutes)
        assertTrue(activity.all { it.intervals.isEmpty() })
        val csv = backup.exportCsv()
        assertTrue(csv.contains(""""false","720","1","2024-01-01""""))
        assertTrue(csv.contains(""""false","","0","""""))
        assertFalse(csv.contains(steam.accountId))
        management.trash(setOf(MediaRef(MediaKind.GAME, other)))
        assertEquals(pc, (games as PlatformActivitySource).platformActivity.first().single().gameId)
    }

    @Test
    fun platformTotalsAreIndependentOfManualNotesAndUnrelatedReleases() = libraryTest {
        val plan = games.previewStoreGames(listOf(steam, steam, epic))
        assertTrue(games.games.first().isEmpty())
        assertEquals(2, plan.size)
        assertTrue(plan.all { it.selectedByDefault })
        val (pc, other) = games.confirmStoreGames(plan)
        assertNotEquals(pc, other)
        val console = games.saveGame(null, GameDraft("Rivers", "Switch", priorMinutes = 300))
        val dlc = games.saveGame(null, GameDraft("Rivers", "Switch", priorMinutes = 60))
        games.addRelation(GameRelation(pc, other, GameRelationType.OTHER_PLATFORM))
        games.addRelation(GameRelation(other, console, GameRelationType.EDITION_OF))
        games.addRelation(GameRelation(dlc, console, GameRelationType.DLC_OF))
        games.logSession(pc, LocalDate(2024, 1, 1), 10, "Run")
        suspend fun total() = gameGroup(pc, games.games.first(), games.relations.first()).sumOf { it.totalMinutes }
        assertEquals(1200, total())
        assertTrue(games.previewStoreGames(listOf(steam, epic)).all { it.action == StoreAction.UNCHANGED })
        assertEquals(1200, total())
        val update = games.previewStoreGames(listOf(steam.copy(minutes = 780)))
        assertEquals(StoreAction.UPDATE, update.single().action)
        games.confirmStoreGames(update)
        assertEquals(1260, total())
        assertEquals("Run", games.games.first().single { it.id == pc }.sessions.single().note)
        val ref = MediaRef(MediaKind.GAME, pc)
        assertEquals(GamePage.Steam.resolve("42"), enrichment.links(ref).first().single())
        management.trash(setOf(ref))
        assertEquals(StoreAction.TRASHED, games.previewStoreGames(listOf(steam)).single().action)
        management.restore(setOf(ref))
        assertEquals(1260, total())
    }

    @Test
    fun epicSignInRefreshesOneSnapshotPerAccountWithoutCreatingSessions() = libraryTest {
        suspend fun preview(account: String, seconds: Int?): StorePreview {
            val counters = if (seconds == null) "" else """{"artifactId":"app","totalTime":$seconds}"""
            val game = Json.parseToJsonElement("""{"namespace":"ns","catalogItemId":"item","appName":"app"}""")
            val batch = epicGames(account, listOf(game.jsonObject), Json.parseToJsonElement("[$counters]").jsonArray) { _, _ ->
                buildJsonObject { put("title", "Game") }
            }
            return games.previewStoreGames(batch.games).single()
        }
        val account = "a".repeat(32)
        val initial = preview(account, 3600)
        assertTrue(games.games.first().isEmpty())
        val id = games.confirmStoreGames(listOf(initial)).single()
        assertEquals(StoreAction.UNCHANGED, preview(account, 3600).action)
        assertEquals(StoreAction.UNCHANGED, preview(account, null).action)
        assertEquals(StoreAction.REVIEW, preview(account, 0).action)
        val next = preview(account, 3900)
        assertEquals(StoreAction.UPDATE, next.action)
        assertEquals(id, games.confirmStoreGames(listOf(next)).single())
        val other = preview("b".repeat(32), 600)
        assertNull(other.previous)
        assertEquals(id, games.confirmStoreGames(listOf(other)).single())
        val game = games.games.first().single()
        assertEquals(2, game.holdings.size)
        assertEquals(75L, game.totalMinutes)
        assertTrue(game.sessions.isEmpty())
    }

    @Test
    fun exactSteamBindingRequiresReviewAndPreservesPersonalFields() = libraryTest {
        val details = GameDraft("User title", "PC", "Deluxe", priorMinutes = 700, rating = 17, notes = "My review")
        val pc = games.saveGame(null, details, GamePage.Steam.resolve("42"))
        val row = games.previewStoreGames(listOf(steam)).single()
        assertEquals(StoreAction.REVIEW, row.action)
        assertFalse(row.selectedByDefault)
        assertTrue(row.canConfirm)
        assertEquals(pc, games.confirmStoreGames(listOf(row)).single())
        assertEquals(details, games.games.first().single().details)
        assertEquals(720, games.games.first().single().totalMinutes)
        val regression = games.previewStoreGames(listOf(steam.copy(minutes = 600))).single()
        assertEquals(StoreAction.REVIEW, regression.action)
        assertEquals(720, regression.previousMinutes)
        val missing = games.previewStoreGames(listOf(steam.copy(minutes = null))).single()
        assertEquals(StoreAction.UNCHANGED, missing.action)
        assertEquals(720, games.games.first().single().totalMinutes)
        games.confirmStoreGames(listOf(regression))
        assertEquals(600, games.games.first().single().totalMinutes)
    }

    @Test
    fun staleSelectionRollsBackWholeBatchAndAmbiguousLinksNeverAutoMatch() = libraryTest {
        val plan = games.previewStoreGames(listOf(epic, steam))
        val page = GamePage.Steam.resolve("42")
        games.saveGame(null, GameDraft("A", "PC"), page)
        games.saveGame(null, GameDraft("B", "Switch"), page)
        assertFailsWith<ImportChangedException> { games.confirmStoreGames(plan) }
        val review = games.previewStoreGames(listOf(steam)).single()
        assertTrue(review.ambiguous)
        assertFalse(review.canConfirm)
        assertFailsWith<IllegalArgumentException> { games.confirmStoreGames(listOf(review)) }
        assertEquals(2, games.games.first().size)
        val duplicate = games.previewStoreGames(listOf(epic, epic.copy(minutes = 33))).single()
        assertFalse(duplicate.canConfirm)
    }

    @Test
    fun unknownTimeAndDistinctAccountsSurviveSelectiveBackupAndJournalUpdates() = libraryTest {
        val other = steam.copy(accountId = "76561198000000002", minutes = 20)
        val plan = games.previewStoreGames(listOf(steam, other, epic.copy(minutes = null)))
        val (id, same, extra) = games.confirmStoreGames(plan)
        assertEquals(id, same)
        val records = games.games.first()
        assertEquals(740, records.single { it.id == id }.totalMinutes)
        assertNull(records.single { it.id == extra }.storeMinutes)
        val ref = MediaRef(MediaKind.GAME, id)
        val only = backup.exportSelection(setOf(ref), false)
        val dir = Files.createTempDirectory("momently-holdings-copy")
        val copy = openMediaLibrary(dir.resolve("copy.db"))
        try {
            copy.backup.restore(only)
            assertEquals(records.single { it.id == id }, copy.games.games.first().single())
            games.confirmStoreGames(games.previewStoreGames(listOf(steam.copy(minutes = 780))))
            copy.backup.applyMerged(only, backup.exportSelection(setOf(ref), false))
            assertEquals(800, copy.games.games.first().single().totalMinutes)
            assertEquals(StoreAction.UNCHANGED, copy.games.previewStoreGames(listOf(other)).single().action)
        } finally {
            copy.close()
            dir.toFile().deleteRecursively()
        }
    }
}
