package app.momently

import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class DesktopRollbackTest {
    private val settings = VaultSettings(password = "fixture recovery password")
    private class Session(val root: Path) {
        val original = root.resolve("original/momently.db")
        val control = root.resolve(".original.location")
        fun location(openCopy: (Path) -> MediaLibrary = { openMediaLibrary(it) }) =
            DesktopLocation({ original }, { openMediaLibrary(original) }, openCopy)
    }

    private fun isolated(test: suspend Session.() -> Unit) = runBlocking {
        val root = Files.createTempDirectory("rollback").toRealPath()
        try { Session(root).test() } finally { root.toFile().deleteRecursively() }
    }

    private suspend fun DesktopLocation.session(action: suspend MediaLibrary.() -> Unit) {
        val library = open()
        try { library.action() } finally { library.close() }
    }

    @Test fun switchesOnlyAfterSnapshotAndRetainsRecentScreenshotsAcrossRestarts() = isolated {
        val current = location()
        val image = ByteArrayOutputStream().apply {
            ImageIO.write(BufferedImage(6, 8, BufferedImage.TYPE_INT_RGB), "png", this)
        }.toByteArray()
        var shot = ""
        var staged = root
        current.session {
            val game = games.saveGame(null, GameDraft("Puzzle"))
            val vault = checkNotNull(backup.vault)
            val version = vault.backup(settings)
            val extra = games.saveGame(null, GameDraft("Added later"))
            val latest = vault.backup(settings)
            current.rollback(vault, settings, version, latest.id)
            staged = checkNotNull(current.status.value.pending)
            assertTrue(current.status.value.rollback)
            assertFails { current.request(Files.createTempDirectory(root, "move")) }
            shot = screenshots.add(ScreenshotDraft(game, "after.png"), image).id
            screenshots.add(ScreenshotDraft(extra, "other.png"), image)
            movies.addMovie("After consent", null, null, null)
            assertFalse(Files.readAllBytes(control.resolve("current")).decodeToString().contains(settings.password))
        }
        val restart = location()
        restart.session {
            assertEquals(MoveOutcome.RESTORED, restart.status.value.outcome)
            assertEquals(1, restart.status.value.unmatched)
            assertEquals("Puzzle", games.games.first().single().details.title)
            assertTrue(movies.entries.first().isEmpty())
            assertContentEquals(image, screenshots.read(shot))
            assertEquals(1, screenshots.list().first().size)
            assertEquals(1, search("Puzzle").first().size)
            val vault = checkNotNull(backup.vault)
            assertEquals(0, vault.status().hours)
            assertTrue(vault.history(settings).isEmpty())
            assertFails { openDesktopLibrary(staged.toString()) }
        }
        location().session {
            assertEquals(1, games.games.first().size)
            assertContentEquals(image, screenshots.read(shot))
        }
        val safety = Files.list(control).use { stream ->
            stream.filter { it.fileName.toString().startsWith("safety-") }.toList().single()
        }
        for (folder in listOf(original.parent, safety)) {
            val library = openDesktopLibrary(folder.toString())
            try {
                assertEquals(2, library.games.games.first().size)
                assertEquals("After consent", library.movies.entries.first().single().title)
                assertEquals(2, library.screenshots.list().first().size)
                assertContentEquals(image, library.screenshots.read(shot))
                assertEquals(if (folder == safety) 0 else 2, checkNotNull(library.backup.vault).history(settings).size)
            } finally { library.close() }
        }
    }

    private suspend fun Session.plan(): Path {
        val now = location()
        now.session {
            val vault = checkNotNull(backup.vault)
            games.saveGame(null, GameDraft("Snapshot"))
            val version = vault.backup(settings)
            games.saveGame(null, GameDraft("Current"))
            now.rollback(vault, settings, version, version.id)
        }
        return checkNotNull(now.status.value.pending)
    }

    @Test fun cancelledRollbackRemovesTheUnchangedCopyAndLeavesTheActiveLibraryAlone() = isolated {
        val now = location()
        now.session {
            val vault = checkNotNull(backup.vault)
            games.saveGame(null, GameDraft("Snapshot"))
            val version = vault.backup(settings)
            games.saveGame(null, GameDraft("Current"))
            val latest = vault.backup(settings)
            assertFailsWith<VaultChanged> { now.rollback(vault, settings, version, version.id) }
            assertNull(now.status.value.pending)
            now.rollback(vault, settings, version, latest.id)
            val candidate = checkNotNull(now.status.value.pending)
            now.request(null)
            assertTrue(Files.notExists(candidate))
            assertNull(now.status.value.pending)
        }
        location().session { assertEquals(2, games.games.first().size) }
    }

    @Test fun cancellingAfterAnUnexpectedWritePreservesItAndExplainsTheLeftover() = isolated {
        val now = location()
        now.session {
            games.saveGame(null, GameDraft("First"))
            val vault = checkNotNull(backup.vault)
            val version = vault.backup(settings)
            now.rollback(vault, settings, version, version.id)
            val folder = checkNotNull(now.status.value.pending)
            val foreign = Files.writeString(folder.resolve("unrelated.txt"), "kept")
            now.request(null)
            assertNull(now.status.value.pending)
            assertEquals(folder, now.status.value.leftover)
            assertEquals("kept", Files.readString(foreign))
            games.saveGame(null, GameDraft("Later"))
        }
        location().session { assertEquals(2, games.games.first().size) }
    }

    @Test fun changedCandidateDoesNotSwitchOrRetry() = isolated {
        val candidate = plan()
        val file = candidate.resolve("momently.db")
        val bytes = Files.readAllBytes(file)
        Files.write(file, bytes + 1.toByte())
        val restart = location()
        restart.session {
            assertEquals(MoveOutcome.ROLLBACK_FAILED, restart.status.value.outcome)
            assertEquals(2, games.games.first().size)
        }
        Files.write(file, bytes)
        location().session { assertEquals(2, games.games.first().size) }
    }

    @Test fun candidateWithAnInjectedScheduleCannotSwitch() = isolated {
        val candidate = plan()
        val name = Files.createDirectories(candidate.resolve("momently.db.vault/device")).resolve("schedule")
        Files.writeString(name, "unexpected")
        val restart = location()
        restart.session {
            assertEquals(MoveOutcome.ROLLBACK_FAILED, restart.status.value.outcome)
            assertEquals(2, games.games.first().size)
        }
        assertEquals("unexpected", Files.readString(name))
    }

    @Test fun emptyActiveDatabaseNeverOpensAsANewLibrary() = isolated {
        val candidate = plan()
        location().session { assertEquals(1, games.games.first().size) }
        val database = candidate.resolve("momently.db")
        Files.write(database, byteArrayOf())
        assertFails { location().open() }
        assertEquals(0L, Files.size(database))
    }

    @Test fun failedReopenKeepsTheOldLibraryAndDoesNotRetry() = isolated {
        plan()
        val restart = location { error("Failed trial open") }
        restart.session {
            assertEquals(MoveOutcome.ROLLBACK_FAILED, restart.status.value.outcome)
            assertEquals(2, games.games.first().size)
        }
        location().session { assertEquals(2, games.games.first().size) }
    }
}
