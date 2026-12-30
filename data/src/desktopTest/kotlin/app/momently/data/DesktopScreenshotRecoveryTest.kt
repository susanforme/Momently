package app.momently.data

import app.momently.media.*
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

class DesktopScreenshotRecoveryTest {
    private fun snapshots(test: suspend (Path, Path) -> Unit) = runBlocking {
        val root = Files.createTempDirectory("recovery-screenshots").toRealPath()
        try {
            val safety = Files.createTempDirectory(root, "safety").resolve(DATABASE_NAME)
            val candidate = Files.createTempDirectory(root, "restored").resolve(DATABASE_NAME)
            test(safety, candidate)
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    private suspend fun <T> Path.useLibrary(action: suspend MediaLibrary.() -> T): T {
        val library = openMediaLibrary(this)
        return try { library.action() } finally { library.close() }
    }

    private fun image(width: Int) = ByteArrayOutputStream().apply {
        ImageIO.write(BufferedImage(width, 18, BufferedImage.TYPE_INT_RGB), "png", this)
    }.toByteArray()

    @Test
    fun keepsIdsSharedFilesTrashAndValidSessionsButNeverGuessesAnOwnerByName() = snapshots { safety, candidate ->
        val bytes = image(24)
        val (active, removed) = safety.useLibrary {
            val game = games.saveGame(null, GameDraft("Echo"))
            games.logSession(game, LocalDate(2024, 2, 1), 60)
            val session = games.games.first().single().sessions.single().id
            val initial = backup.exportJson()
            candidate.useLibrary { backup.restore(initial) }
            games.logSession(game, LocalDate(2024, 2, 2), 40)
            val later = games.games.first().single().sessions.single { it.id != session }.id
            val draft = ScreenshotDraft(game, "first.png", sessionId = session, description = "Private note")
            val first = screenshots.add(draft, bytes)
            val second = screenshots.add(draft.copy(fileName = "later.png", sessionId = later), bytes)
            screenshots.remove(setOf(second.id))
            val other = games.saveGame(null, GameDraft("Echo", "Console"))
            screenshots.add(ScreenshotDraft(other, "other.png"), bytes)
            first to second
        }
        val before = Files.readAllBytes(safety)
        assertEquals(1, reattachDesktopScreenshots(safety, candidate))
        assertContentEquals(before, Files.readAllBytes(safety))
        candidate.useLibrary {
            val restored = screenshots.list().first().single()
            val trashed = screenshots.removed().first().single()
            assertEquals(active.id, restored.id)
            assertEquals(active.draft, restored.draft)
            assertEquals(removed.id, trashed.id)
            assertEquals(removed.draft.copy(sessionId = null), trashed.draft)
            assertEquals(restored.relativePath, trashed.relativePath)
            assertContentEquals(bytes, screenshots.read(restored.id))
            screenshots.undo(setOf(trashed.id))
            assertContentEquals(bytes, screenshots.read(trashed.id))
        }
        assertFails { reattachDesktopScreenshots(safety, candidate) }
        safety.useLibrary {
            assertEquals(2, screenshots.list().first().size)
            assertEquals(removed, screenshots.removed().first().single())
        }
    }

    @Test
    fun protectsCoversMatchingLegacyScreenshotsPurgedCopiesAndMissingOwners() = snapshots { safety, candidate ->
        val originals = listOf(image(20), image(21), image(22), image(23))
        safety.useLibrary {
            val refs = originals.mapIndexed { i, bytes ->
                val ref = MediaRef(MediaKind.GAME, games.saveGame(null, GameDraft("Game $i")))
                enrichment.setArtwork(ref, inspectArtwork(bytes))
                ref
            }
            val initial = backup.exportJson(true)
            candidate.useLibrary { backup.restore(initial) }
            enrichment.setArtwork(refs[0], inspectArtwork(originals[0]), ArtworkRole.SCREENSHOT)
            val purge = screenshots.add(ScreenshotDraft(refs[1].id, "private.png"), originals[1])
            screenshots.remove(setOf(purge.id))
            screenshots.purge(setOf(purge.id))
            val missing = games.saveGame(null, GameDraft("Only in safety"))
            screenshots.add(ScreenshotDraft(missing, "missing.png"), originals[2])
        }
        assertEquals(1, reattachDesktopScreenshots(safety, candidate))
        candidate.useLibrary {
            assertTrue(screenshots.list().first().isEmpty())
            val sql = backup as SqlLibraryBackup
            assertEquals(originals.take(3).map { it.originalDigest() }.toSet(), sql.database.privateDigests(sql.files))
            assertEquals(1, backup.preview(backup.exportJson(true)).originals)
        }
    }

    @Test
    fun rollsBackLinksAndFilesOnDamageAndRejectsSidecarsOrAliases() = snapshots { safety, candidate ->
        val shot = safety.useLibrary {
            val game = games.saveGame(null, GameDraft("Gallery"))
            val initial = backup.exportJson()
            candidate.useLibrary { backup.restore(initial) }
            screenshots.add(ScreenshotDraft(game, "first.png", capturedAt = "2024-04-01"), image(24))
            screenshots.add(ScreenshotDraft(game, "second.png", capturedAt = "2024-02-01"), image(26))
        }
        assertFails { reattachDesktopScreenshots(safety, safety) }
        val sidecar = Files.createFile(candidate.resolveSibling("$DATABASE_NAME-wal"))
        assertFails { reattachDesktopScreenshots(safety, candidate) }
        Files.delete(sidecar)
        val file = safety.resolveSibling("$DATABASE_NAME.originals").resolve(shot.relativePath)
        Files.write(file, byteArrayOf(1))
        assertFails { reattachDesktopScreenshots(safety, candidate) }
        candidate.useLibrary { assertTrue(screenshots.list().first().isEmpty()) }
        Files.walk(candidate.resolveSibling("$DATABASE_NAME.originals")).use { paths ->
            assertTrue(paths.noneMatch { Files.isRegularFile(it) })
        }
        Files.write(file, image(26))
        assertEquals(0, reattachDesktopScreenshots(safety, candidate))
        candidate.useLibrary { assertEquals(2, screenshots.list().first().size) }
    }
}
