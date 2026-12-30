package app.momently.data

import app.momently.data.vault.JournalVault
import app.momently.media.*
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import javax.imageio.ImageIO
import kotlin.test.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class DesktopRecoveryTest {
    private val settings = VaultSettings(password = "Recovery test passphrase", artwork = true)
    private val MediaLibrary.vault get() = checkNotNull(backup.vault)

    private fun library(test: suspend MediaLibrary.(Path) -> Unit) = runBlocking {
        val root = Files.createTempDirectory("recovery-test").toRealPath()
        val library = openMediaLibrary(root.resolve("current.db"))
        try {
            library.test(root)
        } finally {
            library.close()
            root.toFile().deleteRecursively()
        }
    }

    private fun picture(width: Int) = ByteArrayOutputStream().apply {
        ImageIO.write(BufferedImage(width, 18, BufferedImage.TYPE_INT_RGB), "png", this)
    }.toByteArray()

    @Test
    fun verifiesAndStagesAnOlderEncryptedVersionWithoutChangingCurrentDataOrScreenshots() = library { root ->
        val id = movies.addMovie("Original title", null, null, null)
        movies.addWatch(id, WatchDraft(null, "Original event"))
        val cover = picture(18)
        val ref = MediaRef(MediaKind.MOVIE, id)
        enrichment.setArtwork(ref, inspectArtwork(cover))
        val game = games.saveGame(null, GameDraft("Journey"))
        val frame = picture(20)
        val shot = screenshots.add(ScreenshotDraft(game, "Private.png"), frame)
        val original = vault.backup(settings)
        movies.editMovie(id, "Updated title", null)
        val newest = vault.backup(settings)
        val expected = backup.exportJson(true)
        val before = vault.history(settings)

        val summary = vault.verifyDesktopRecovery(settings, original, newest.id)
        assertEquals(BackupSummary(1, 1, 0, 0, 1, true, originals = 1), summary)
        val folder = Files.createTempDirectory(root, "candidate")
        val database = folder.resolve(DATABASE_NAME)
        assertEquals(summary, vault.stageDesktopRecovery(settings, original, newest.id, database))
        assertEquals(setOf(DATABASE_NAME, "$DATABASE_NAME.originals"), folder.toFile().list()!!.toSet())
        val restored = openMediaLibrary(database)
        try {
            assertEquals("Original title", restored.movies.entries.first().single().title)
            assertContentEquals(cover, restored.enrichment.artwork(ref).first()?.bytes)
            assertTrue(restored.screenshots.list().first().isEmpty())
            assertTrue(restored.vault.history(settings).isEmpty())
        } finally {
            restored.close()
        }
        assertEquals(before, vault.history(settings))
        assertEquals(expected, backup.exportJson(true))
        assertContentEquals(frame, screenshots.read(shot.id))
    }

    @Test
    fun rejectsStaleOrForgedSelectionsAndDamagedBlocksWithoutPublishingAnything() = library { root ->
        movies.addMovie("One", null, null, null)
        val version = vault.backup(settings)
        val destination = Files.createTempDirectory(root, "stage").resolve(DATABASE_NAME)
        assertFailsWith<VaultLocked> {
            vault.verifyDesktopRecovery(VaultSettings(encrypted = false), version, version.id)
        }
        assertFailsWith<VaultLocked> {
            vault.verifyDesktopRecovery(VaultSettings(password = "Password is wrong"), version, version.id)
        }
        assertFailsWith<VaultChanged> { vault.verifyDesktopRecovery(settings, version, "stale") }
        assertFailsWith<VaultChanged> {
            vault.verifyDesktopRecovery(settings, version.copy(artwork = false), version.id)
        }
        val store = root.resolve("current.db.vault/backups/default/momently-v1")
        val block = Files.list(store.resolve("objects")).use { it.findFirst().get() }
        Files.write(block, byteArrayOf(1))
        assertFails { vault.stageDesktopRecovery(settings, version, version.id, destination) }
        assertTrue(Files.list(destination.parent).use { it.count() == 0L })
        assertEquals("One", movies.entries.first().single().title)
    }

    @Test
    fun rejectsPointerChangesDuringVerificationAndOccupiedDestinations() = library { root ->
        val version = vault.backup(settings)
        val existing = Files.write(Files.createTempDirectory(root, "occupied").resolve(DATABASE_NAME), byteArrayOf(5))
        assertFails { vault.stageDesktopRecovery(settings, version, version.id, existing) }
        assertContentEquals(byteArrayOf(5), Files.readAllBytes(existing))
        assertFailsWith<VaultChanged> {
            (vault as JournalVault).verifyRecovery(settings, version, version.id) {
                Files.delete(root.resolve("current.db.vault/backups/default/momently-v1/head"))
                BackupSummary(0, 0, 0, 0, 0, true)
            }
        }
    }

    @Test
    fun cleansPrivateScratchOnCancellationAndFailure() = runBlocking {
        for (failure in listOf(CancellationException(), IllegalStateException())) {
            lateinit var parent: Path
            val thrown = assertFails {
                withRecoveryDatabase { db ->
                    parent = db.parent
                    if ("posix" in parent.fileSystem.supportedFileAttributeViews()) {
                        assertEquals(PosixFilePermissions.fromString("rwx------"), Files.getPosixFilePermissions(parent))
                    }
                    openMediaLibrary(db).close()
                    Files.write(Files.createDirectory(parent.resolve("originals")).resolve("file"), byteArrayOf(9))
                    throw failure
                }
            }
            assertSame(failure, thrown)
            assertFalse(Files.exists(parent))
        }
    }
}
