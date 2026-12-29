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
            val original = openMediaLibrary(path)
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
            val reopened = openMediaLibrary(path)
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

    @Test
    fun correctingOneSessionPreservesIdentityAndPriorTime() = runTest {
        val directory = Files.createTempDirectory("momently-correction-")
        val path = directory.resolve("library.db")
        val initial = LocalDate(2024, 3, 1)
        val corrected = LocalDate(2024, 2, 29)
        val future = LocalDate(9999, 12, 31)
        try {
            val original = openMediaLibrary(path)
            val before = try {
                val library = original.games
                val id = library.saveGame(null, GameDraft("Horizon", priorMinutes = 60))
                library.logSession(id, initial, 45)
                library.logSession(id, initial, 15)
                val game = library.games.first().single()
                val sessionId = game.sessions.first().id
                assertFailsWith<IllegalArgumentException> { library.editSession(sessionId, initial, 0) }
                assertFailsWith<IllegalArgumentException> { library.editSession(sessionId, future, 20) }
                assertFailsWith<IllegalArgumentException> { library.logSession(id, future, 20) }
                assertFailsWith<IllegalStateException> { library.editSession("missing", initial, 20) }
                assertEquals(game, library.games.first().single())
                library.editSession(sessionId, corrected, 30)
                game
            } finally {
                original.close()
            }

            val reopened = openMediaLibrary(path)
            try {
                val game = reopened.games.games.first().single()
                assertEquals(before.details, game.details)
                assertEquals(135L, game.totalMinutes)
                assertEquals(
                    listOf(before.sessions.last(), before.sessions.first().copy(date = corrected, minutes = 30)),
                    game.sessions,
                )
            } finally {
                reopened.close()
            }
        } finally {
            directory.toFile().deleteRecursively()
        }
    }
}
