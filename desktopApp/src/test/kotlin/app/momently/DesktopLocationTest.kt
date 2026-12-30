package app.momently

import app.momently.data.openMediaLibrary
import app.momently.media.GameDraft
import app.momently.media.MediaLibrary
import app.momently.media.ScreenshotDraft
import app.momently.media.screenshots
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class DesktopLocationTest {
    private class Session(val root: Path) {
        val database = root.resolve("old/momently.db")
        val target = Files.createTempDirectory(root, "next")
        fun location(openCopy: (Path) -> MediaLibrary = { openMediaLibrary(it) }) =
            DesktopLocation({ database }, { openMediaLibrary(database) }, openCopy)
    }

    private fun isolated(test: suspend Session.() -> Unit) = runBlocking {
        val root = Files.createTempDirectory("momently-move").toRealPath()
        try {
            Session(root).test()
        } finally {
            Files.walk(root).use { files -> files.sorted(Comparator.reverseOrder()).forEach(Files::delete) }
        }
    }

    private suspend fun DesktopLocation.session(block: suspend MediaLibrary.() -> Unit) {
        val library = open()
        try { library.block() } finally { library.close() }
    }

    @Test fun restartMovesLatestCommitAndImagesAndKeepsTheOriginal() = isolated {
        val request = location()
        val bytes = ByteArrayOutputStream().apply {
            ImageIO.write(BufferedImage(2, 3, BufferedImage.TYPE_INT_RGB), "png", this)
        }.toByteArray()
        var id = ""
        request.session {
            val game = games.saveGame(null, GameDraft("First"))
            id = screenshots.add(ScreenshotDraft(game, "one.png"), bytes).id
            request.request(target)
            assertEquals(target, request.status.value.pending)
            assertEquals(0L, Files.list(target).use { it.count() })
            games.saveGame(null, GameDraft("After confirmation"))
            assertFails { location().open() }
            assertFails { openDesktopLibrary(database.parent.toString()) }
        }
        val next = location()
        next.session {
            assertEquals(MoveOutcome.OPENED_COPY, next.status.value.outcome)
            assertEquals(2, games.games.first().size)
            assertContentEquals(bytes, screenshots.read(id))
            assertEquals(1, search("After confirmation").first().size)
            games.saveGame(null, GameDraft("New folder only"))
            assertFails { openDesktopLibrary(target.toString()) }
        }
        val old = openDesktopLibrary(database.parent.toString())
        try { assertEquals(2, old.games.games.first().size) } finally { old.close() }
        Files.move(database.parent, root.resolve("archived"))
        location().session { assertEquals(3, games.games.first().size) }
        assertFalse(Files.exists(database.parent))
    }

    @Test fun cancelledOrStaleRequestsNeverOverwriteOtherFiles() = isolated {
        val request = location()
        request.session {
            games.saveGame(null, GameDraft("Only"))
            request.request(target)
            request.request(null)
            assertNull(request.status.value.pending)
        }
        val again = location()
        again.session {
            assertEquals(0L, Files.list(target).use { it.count() })
            again.request(target)
        }
        val marker = Files.writeString(target.resolve("personal.txt"), "kept")
        val retry = location()
        retry.session {
            assertEquals(MoveOutcome.KEPT_SOURCE, retry.status.value.outcome)
            assertEquals(1, games.games.first().size)
            assertFails { retry.request(target) }
            assertEquals("kept", Files.readString(marker))
        }
        assertFalse(Files.exists(target.resolve("momently.db")))
        location().session { assertEquals(1, games.games.first().size) }
    }

    @Test fun openFailureKeepsSelectionAndDoesNotRetryAnUnconfirmedCopy() = isolated {
        val request = location()
        request.session {
            games.saveGame(null, GameDraft("Kept"))
            request.request(target)
        }
        val failed = location { error("Simulated reopen failure") }
        failed.session {
            assertEquals(MoveOutcome.KEPT_SOURCE, failed.status.value.outcome)
            assertEquals(1, games.games.first().size)
            games.saveGame(null, GameDraft("Local change"))
        }
        assertTrue(Files.isRegularFile(target.resolve("momently.db")))
        location().session { assertEquals(2, games.games.first().size) }
    }

    @Test fun unavailableActiveFolderNeverOpensAnEmptyOrStaleLibrary() = isolated {
        val request = location()
        request.session {
            games.saveGame(null, GameDraft("First"))
            request.request(target)
        }
        location().session { games.saveGame(null, GameDraft("Second")) }
        val hidden = Files.move(target, root.resolve("detached"))
        assertFails { location().open() }
        assertFalse(Files.exists(target))
        Files.move(hidden, target)
        location().session { assertEquals(2, games.games.first().size) }
    }

    @Test fun lostPointerCannotSilentlySelectOldData() = isolated {
        val request = location()
        request.session { request.request(target) }
        location().session { games.saveGame(null, GameDraft("Important")) }
        val pointer = root.resolve(".old.location/current")
        val saved = Files.move(pointer, root.resolve("saved"))
        assertFails { location().open() }
        Files.move(saved, pointer)
        location().session { assertEquals("Important", games.games.first().single().details.title) }
    }

    @Test fun reservedDestinationCannotBeOpenedOrReusedByAnotherSession() = isolated {
        val request = location()
        request.session { request.request(target) }
        app.momently.data.DesktopDirectoryLock.acquire(target, reserveEmpty = true).use {
            assertFails { openDesktopLibrary(target.toString()) }
            val next = location()
            next.session { assertEquals(MoveOutcome.KEPT_SOURCE, next.status.value.outcome) }
            assertTrue(Files.exists(target.resolve(".momently.lock")))
        }
        assertEquals(0L, Files.list(target).use { it.count() })
    }

    @Test fun aReplacedPendingFolderDoesNotReceiveTheLibrary() = isolated {
        val request = location()
        request.session { request.request(target) }
        Files.move(target, root.resolve("detached"))
        Files.createDirectory(target)
        val next = location()
        next.session { assertEquals(MoveOutcome.KEPT_SOURCE, next.status.value.outcome) }
        assertEquals(0L, Files.list(target).use { it.count() })
    }
}
