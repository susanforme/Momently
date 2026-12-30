package app.momently.data

import app.momently.media.GameDraft
import app.momently.media.ScreenshotDraft
import app.momently.media.screenshots
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import javax.imageio.ImageIO
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue

class DesktopWorkingDirectoryTest {
    private fun folders(test: suspend (Path, Path) -> Unit) = runBlocking {
        val root = Files.createTempDirectory("momently-folder-test")
        try {
            test(Files.createTempDirectory(root, "source"), Files.createTempDirectory(root, "target"))
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun estimatesTheActualOpenDatabaseAndOriginalsWithoutWritingToTheCandidate() = folders { source, target ->
        val database = source.resolve("custom.db")
        val library = openMediaLibrary(database)
        try {
            val game = library.games.saveGame(null, GameDraft("Local"))
            val image = ByteArrayOutputStream().apply {
                ImageIO.write(BufferedImage(22, 19, BufferedImage.TYPE_INT_RGB), "png", this)
            }.toByteArray()
            library.screenshots.add(ScreenshotDraft(game, "sample.png"), image)
            val probe = assertNotNull(library.backup.desktopWorkingDirectory())
            val report = probe.inspect(target)
            assertEquals(source.toRealPath(), report.current)
            assertEquals(image.size.toLong(), report.originalBytes)
            assertTrue(report.databaseBytes >= Files.size(database))
            assertNull(report.issue)
            assertTrue(checkNotNull(report.availableBytes) >= report.requiredBytes)
            assertEquals(DirectoryIssue.NESTED, probe.inspect(source).issue)
            assertEquals(DirectoryIssue.NESTED, probe.inspect(source.parent).issue)
            assertEquals(DirectoryIssue.NESTED, probe.inspect(source.resolve("custom.db.originals")).issue)
            assertEquals(DirectoryIssue.INVALID, probe.inspect(database).issue)
            assertEquals(0L, Files.list(target).use { it.count() })
            assertEquals(game, library.games.games.first().single().id)
        } finally {
            library.close()
        }
    }

    @Test
    fun rechecksAvailableSpaceAndExistingFilesWithoutTouchingEitherDirectory() = folders { source, target ->
        val database = Files.write(source.resolve("work.db"), ByteArray(200))
        Files.write(source.resolve("work.db-wal"), ByteArray(100))
        var space = 299L
        val probe = DesktopWorkingDirectory(database) { space }
        assertEquals(DirectoryIssue.CAPACITY, probe.inspect(target).issue)
        space++
        assertNull(probe.inspect(target).issue)
        val existing = Files.write(target.resolve("personal.txt"), byteArrayOf(37))
        assertEquals(DirectoryIssue.OCCUPIED, probe.inspect(target).issue)
        assertContentEquals(byteArrayOf(37), Files.readAllBytes(existing))
        assertEquals(200L, Files.size(database))
    }

    @Test
    fun rejectsUnprotectedOrRevokedAccessAndAllowsRetry() = folders { source, target ->
        assumeTrue(Files.getFileStore(target).supportsFileAttributeView("posix"))
        val probe = DesktopWorkingDirectory(Files.write(source.resolve("work.db"), byteArrayOf(0)))
        try {
            for (mode in listOf("r-x------", "rwxr-xr-x")) {
                Files.setPosixFilePermissions(target, PosixFilePermissions.fromString(mode))
                assertEquals(DirectoryIssue.PERMISSION, probe.inspect(target).issue)
            }
        } finally {
            Files.setPosixFilePermissions(target, PosixFilePermissions.fromString("rwx------"))
        }
        assertNull(probe.inspect(target).issue)
        assertEquals(0L, Files.list(target).use { it.count() })
    }
}
