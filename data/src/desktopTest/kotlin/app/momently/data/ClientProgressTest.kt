package app.momently.data

import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class ClientProgressTest {
    private val award = PlatformAward("10", "Hidden", true, 1700000000L, hidden = true)
    private val input = PlatformSnapshot(PlatformSource.PSN, "Playnite", "one", "PS5:A", "Beta", listOf(award))
    private val MediaLibrary.progress get() = checkNotNull(enrichment.clientProgress)

    private fun library(test: suspend MediaLibrary.() -> Unit) = runBlocking {
        val root = Files.createTempDirectory("client-progress")
        val db = openMediaLibrary(root.resolve("client.db"))
        try { db.test() } finally { db.close(); root.toFile().deleteRecursively() }
    }

    @Test fun previewOnlyWritesChosenOwnerAndNeverRevertsUnlocks() = library {
        val id = games.saveGame(null, GameDraft("Beta", rating = 9), null)
        val other = input.copy(accountId = "two")
        val preview = progress.review(listOf(input, other))
        assertEquals(id, preview.rows.first().suggested?.id)
        assertNull(preview.rows.first().owner)
        assertTrue(progress.observe(id).first().isEmpty())
        progress.confirm(preview, mapOf(input.identity to id))
        assertEquals(input, progress.observe(id).first().single())
        val rollback = input.copy(awards = listOf(award.copy(unlocked = false, unlockedAt = null)))
        assertFalse(progress.review(listOf(rollback)).rows.single().changed)
        assertEquals(9, games.games.first().single().details.rating)
        progress.remove(id, input)
        assertTrue(progress.observe(id).first().isEmpty())
        assertEquals(id, games.games.first().single().id)
    }

    @Test fun staleReviewRollsBackBatchAndSameNameDoesNotMergeEditions() = library {
        val other = input.copy(externalId = "PS4:B")
        val review = progress.review(listOf(input, other))
        val id = progress.confirm(review, mapOf(other.identity to null)).single()
        assertFailsWith<ImportChangedException> {
            progress.confirm(review, mapOf(input.identity to null, other.identity to null))
        }
        assertEquals(1, games.games.first().size)
        val second = progress.confirm(progress.review(listOf(input)), mapOf(input.identity to null)).single()
        assertNotEquals(id, second)
        assertEquals(2, games.games.first().size)
    }

    @Test fun switchReplacesDailyCountersAndRoundTripsWithoutSyntheticSessions() = library {
        val item = PlatformSnapshot(PlatformSource.SWITCH, "nxapi", "owner", "123", "Example",
            days = mapOf("2025-01-01" to 12L))
        val id = progress.confirm(progress.review(listOf(item)), mapOf(item.identity to null)).single()
        val newer = item.copy(days = mapOf("2025-01-01" to 10L, "2025-01-02" to 25L))
        progress.confirm(progress.review(listOf(newer)), mapOf(item.identity to id))
        val game = games.games.first().single()
        assertEquals(35L, game.totalMinutes)
        assertTrue(game.sessions.isEmpty())
        assertEquals(GameStatus.PLAYING, game.details.status)
        val history = (games as PlatformActivitySource).platformActivity.first().single()
        assertEquals(35, history.intervals.sumOf { it.minutes })
        assertNull(history.lifetimeMinutes)
        val json = backup.exportJson()
        library {
            backup.restore(json)
            assertEquals(newer, progress.observe(id).first().single())
            assertEquals(35L, games.games.first().single().totalMinutes)
        }
    }

    @Test fun multipleLocalAccountsShareOneSteamEdition() = library {
        val entries = listOf("76561198000000001", "76561198000000002").map {
            input.copy(platform = PlatformSource.STEAM, origin = "Steam",
                accountId = it, externalId = "620", holdingId = "620")
        }
        val ids = progress.confirm(progress.review(entries), entries.associate { it.identity to null })
        assertEquals(1, ids.distinct().size)
        assertEquals(2, progress.observe(ids.first()).first().size)
    }

    @Test fun steamUsesExistingProductAndRejectsAccountOrAppMixups() = library {
        val steam = input.copy(platform = PlatformSource.STEAM, origin = "Steam",
            accountId = "76561198000000001", externalId = "620", holdingId = "620")
        val id = games.saveGame(null, GameDraft("Portal 2"), GamePage.Steam.resolve("620"))
        val preview = progress.review(listOf(steam))
        assertEquals(id, preview.rows.single().owner?.id)
        assertFailsWith<IllegalArgumentException> { progress.confirm(preview, mapOf(steam.identity to null)) }
        progress.confirm(preview, mapOf(steam.identity to id))
        assertFailsWith<IllegalArgumentException> { progress.review(listOf(steam.copy(holdingId = "99"))) }
        assertTrue(progress.review(listOf(steam, steam.copy(title = "Duplicate"))).rows.single().blocked)
    }
}
