package app.momently.data

import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate

class GameDetailsTest {
    @Test
    fun gameDatesAndSessionNotesRoundTripThroughBackupAndTrash() = runTest {
        val folder = Files.createTempDirectory("momently-game-details")
        val start = LocalDate(2024, 2, 29)
        val finish = LocalDate(2024, 3, 5)
        val details = GameDraft(
            "Blue Bridge", platform = "PC", status = GameStatus.COMPLETED, developer = "Lighthouse",
            publisher = "Paper", genre = "Puzzle", releaseDate = LocalDate(2022, 4, 19),
            startedOn = start, completedOn = finish,
        )
        try {
            assertFailsWith<IllegalArgumentException> { details.copy(completedOn = LocalDate(2024, 2, 28)) }
            val source = openMediaLibrary(folder.resolve("source.db"))
            val snapshot = try {
                val library = source.games
                val id = library.saveGame(null, details.copy(developer = "Early Access"))
                library.saveGame(id, details)
                assertFailsWith<IllegalArgumentException> {
                    library.saveGame(id, details.copy(completedOn = LocalDate(9999, 12, 31)))
                }
                library.logSession(id, start, 20, "Prologue")
                val session = library.games.first().single().sessions.single()
                library.editSession(session.id, finish, 30)
                assertEquals("Prologue", library.games.first().single().sessions.single().note)
                library.editSession(session.id, finish, 40, "Final chapter")
                val ref = MediaRef(MediaKind.GAME, id)
                source.management.trashEvent(ref, session.id)
                assertEquals("Final chapter", source.management.trashedEvents.first().single().note)
                source.backup.exportJson()
            } finally {
                source.close()
            }
            val target = openMediaLibrary(folder.resolve("target.db"))
            try {
                assertFailsWith<IllegalArgumentException> {
                    target.backup.preview(snapshot.replace("2024-02-29", "2024-03-07"))
                }
                target.backup.restore(snapshot)
                val removed = target.management.trashedEvents.first().single()
                target.management.restoreEvent(removed.ref, removed.eventId)
                val game = target.games.games.first().single()
                assertEquals(details, game.details)
                assertTrue(game.matches("lighthouse"))
                assertEquals(GameSession(removed.eventId, finish, 40, "Final chapter"), game.sessions.single())
                assertEquals(game.id, target.search("paper", SearchFilter(fromYear = 2022, toYear = 2022)).first().single().id)
                assertTrue(target.search("paper", SearchFilter(fromYear = 2023)).first().isEmpty())
                target.games.editSession(removed.eventId, start, 25, "")
                assertEquals("", target.games.games.first().single().sessions.single().note)
            } finally {
                target.close()
            }
        } finally {
            folder.toFile().deleteRecursively()
        }
    }
}
