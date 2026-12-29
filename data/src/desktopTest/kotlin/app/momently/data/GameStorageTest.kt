package app.momently.data

import app.momently.media.GameDraft
import app.momently.media.GameStatus
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate

class GameStorageTest {
    @Test
    fun platformProgressAndEditedSessionsSurviveReopen() = runTest {
        val directory = Files.createTempDirectory("momently-games-")
        val path = directory.resolve("library.db")
        val today = LocalDate(2026, 5, 1)
        val game = GameDraft("Horizon", "PC", "Deluxe", GameStatus.PLAYING, 20, 17, true, "Story")
        try {
            val original = openMovieLibrary(path)
            try {
                val library = original.games
                val id = library.saveGame(null, game)
                library.saveGame(null, GameDraft("Horizon", "Switch"))
                library.logSession(id, today, 75)
                library.logSession(id, today, 15)
                assertFailsWith<IllegalArgumentException> { library.logSession(id, today, 0) }
                library.saveGame(id, game.copy(status = GameStatus.COMPLETED, priorMinutes = 30))
            } finally {
                original.close()
            }
            val reopened = openMovieLibrary(path)
            try {
                val (console, pc) = reopened.games.games.first()
                assertEquals(0L, console.totalMinutes)
                assertTrue(console.sessions.isEmpty())
                assertTrue(pc.matches("deluxe"))
                assertEquals(game.copy(status = GameStatus.COMPLETED, priorMinutes = 30), pc.details)
                assertEquals(listOf(15, 75), pc.sessions.map { it.minutes })
                assertEquals(today, pc.sessions.first().date)
                assertEquals(120L, pc.totalMinutes)
            } finally {
                reopened.close()
            }
        } finally {
            directory.toFile().deleteRecursively()
        }
    }
}
