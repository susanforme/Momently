package app.momently.data

import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

class GamePlatformRecordTest {
    @Test
    fun manualOwnershipAndSessionClockSurviveRestoreAndMerge() = runTest {
        val folder = Files.createTempDirectory("momently-game-platform")
        val source = openMediaLibrary(folder.resolve("source.db"))
        val target = openMediaLibrary(folder.resolve("target.db"))
        try {
            val base = source.games.saveGame(null, GameDraft("Lake", "Steam"))
            val switch = source.games.addPlatform(base, "Nintendo Switch", "Cartridge", "OLED", GameOwnership.OWNED, 300)
            val day = LocalDate(2024, 2, 29)
            source.games.logSession(switch, day, 90, "Harvest", LocalTime(20, 0))
            val backup = source.backup.exportJson()
            target.backup.restore(backup)
            suspend fun restored() = target.games.games.first().single { it.id == switch }
            val copy = restored()
            assertEquals(GameOwnership.OWNED, copy.details.ownership)
            assertEquals("OLED", copy.details.device)
            assertEquals(390L, copy.totalMinutes)
            assertEquals(LocalTime(20, 0), copy.sessions.single().startedAt)
            assertEquals("Harvest", copy.sessions.single().note)
            source.games.editSession(copy.sessions.single().id, day, 45, startedAt = LocalTime(19, 5))
            source.games.saveGame(switch, copy.details.copy(ownership = GameOwnership.LENT))
            target.backup.applyMerged(backup, source.backup.exportJson())
            val updated = restored()
            assertEquals(GameOwnership.LENT, updated.details.ownership)
            assertEquals(345L, updated.totalMinutes)
            assertEquals(LocalTime(19, 5), updated.sessions.single().startedAt)
            assertEquals("Harvest", updated.sessions.single().note)
        } finally {
            source.close()
            target.close()
            folder.toFile().deleteRecursively()
        }
    }
}
