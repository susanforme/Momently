package app.momently.data

import app.momently.media.*
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import javax.imageio.ImageIO
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue

class ClosedLibraryCopyTest {
    private fun folders(test: suspend (Path, Path) -> Unit) = runBlocking {
        val root = Files.createTempDirectory("momently-closed-copy").toRealPath()
        val source = Files.createTempDirectory(root, "原库").resolve("source.db")
        val target = Files.createTempDirectory(root, "target ").resolve("new book.db")
        try {
            openMediaLibrary(source).close()
            test(source, target)
        } finally {
            Files.walk(root).use { paths ->
                paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
            }
        }
    }

    private fun Path.originals() = resolveSibling("$fileName.originals")
    private fun Path.emptyParent() = Files.list(parent).use { it.count() == 0L }
    private fun image() = ByteArrayOutputStream().apply {
        ImageIO.write(BufferedImage(36, 18, BufferedImage.TYPE_INT_RGB), "png", this)
    }.toByteArray()

    @Test
    fun preservesGalleryHistoryUnindexedFilesAndArtworkButLeavesDeviceStateBehind() = folders { source, target ->
        val first = openMediaLibrary(source)
        val shot: Screenshot
        val ref: MediaRef
        val original = image()
        try {
            val owner = first.games.saveGame(null, GameDraft("Sky", "PC"))
            ref = MediaRef(MediaKind.GAME, owner)
            first.enrichment.setArtwork(ref, inspectArtwork(original))
            shot = first.screenshots.add(ScreenshotDraft(owner, "Frame.png"), original)
            first.screenshots.remove(setOf(shot.id))
        } finally {
            first.close()
        }
        val unindexed = Files.write(source.originals().resolve("unindexed"), byteArrayOf(1, 7))
        for (suffix in listOf(".cache", ".vault")) {
            Files.write(Files.createDirectories(source.resolveSibling("${source.fileName}$suffix")).resolve("local"), byteArrayOf(3))
        }
        val oldData = Files.readAllBytes(source)
        copyClosedLibrary(source, target)
        assertContentEquals(oldData, Files.readAllBytes(source))
        assertContentEquals(Files.readAllBytes(unindexed), Files.readAllBytes(target.originals().resolve("unindexed")))
        assertFalse(Files.isSameFile(unindexed, target.originals().resolve("unindexed")))
        assertFalse(Files.exists(target.resolveSibling("${target.fileName}.vault")))
        assertFalse(Files.exists(target.resolveSibling("${target.fileName}.cache")))
        val migrated = openMediaLibrary(target)
        try {
            assertContentEquals(original, migrated.enrichment.artwork(ref).first()?.bytes)
            assertEquals(shot, migrated.screenshots.removed().first().single())
            migrated.screenshots.undo(setOf(shot.id))
            assertContentEquals(original, migrated.screenshots.read(shot.id))
        } finally {
            migrated.close()
        }
        val old = openMediaLibrary(source)
        try {
            assertEquals(shot, old.screenshots.removed().first().single())
        } finally {
            old.close()
        }
    }

    @Test
    fun includesCommittedWalFramesWithoutPublishingSidecars() = folders { source, target ->
        // Keep a test connection idle so SQLite does not checkpoint its final WAL on close.
        DriverManager.getConnection("jdbc:sqlite:$source").use { connection ->
            connection.createStatement().use { statement ->
                statement.execute("PRAGMA journal_mode = WAL")
                statement.execute("PRAGMA wal_autocheckpoint = 0")
                statement.execute("INSERT INTO movie(id, title) VALUES ('film', 'Only in WAL')")
                statement.execute("INSERT INTO personal_movie(movie_id, favorite) VALUES ('film', 1)")
                assertTrue(Files.size(source.resolveSibling("${source.fileName}-wal")) > 0L)
                copyClosedLibrary(source, target)
                assertEquals(1L, Files.list(target.parent).use { it.count() })
            }
        }
        val migrated = openMediaLibrary(target)
        try {
            assertEquals("Only in WAL", migrated.movies.entries.first().single().title)
        } finally {
            migrated.close()
        }
    }

    @Test
    fun cleansFailedCopiesWithoutTouchingSourceAndCanRetry() = folders { source, target ->
        val first = openMediaLibrary(source)
        val bytes = image()
        val shot = try {
            val game = first.games.saveGame(null, GameDraft("Test"))
            first.screenshots.add(ScreenshotDraft(game, "Test.png"), bytes)
        } finally {
            first.close()
        }
        val file = source.originals().resolve(shot.relativePath)
        val damaged = bytes.copyOf().also { it[0] = 0 }
        Files.write(file, damaged)
        assertFails { copyClosedLibrary(source, target) }
        assertContentEquals(damaged, Files.readAllBytes(file))
        assertTrue(target.emptyParent())
        Files.delete(file)
        assertFails { copyClosedLibrary(source, target) }
        assertTrue(target.emptyParent())
        Files.write(file, bytes)
        copyClosedLibrary(source, target)
        assertContentEquals(bytes, Files.readAllBytes(target.originals().resolve(shot.relativePath)))
        assertFails { copyClosedLibrary(source, target) }
    }

    @Test
    fun rejectsBrokenReferencesInvalidTargetsAndExistingFiles() = folders { source, target ->
        val nested = Files.createTempDirectory(source.parent, "nested").resolve("journal.db")
        assertFails { copyClosedLibrary(source, nested) }
        assertTrue(nested.emptyParent())
        Files.write(target, byteArrayOf(42))
        assertFails { copyClosedLibrary(source, target) }
        assertContentEquals(byteArrayOf(42), Files.readAllBytes(target))
        Files.delete(target)
        DriverManager.getConnection("jdbc:sqlite:$source").use { db ->
            db.createStatement().use {
                it.execute("PRAGMA foreign_keys = OFF")
                it.execute("INSERT INTO music_album VALUES ('album', 'missing', 'Title')")
            }
        }
        assertFails { copyClosedLibrary(source, target) }
        assertTrue(target.emptyParent())
    }

    @Test
    fun rejectsDatabaseAliasesWithAmbiguousWalLocation() = folders { source, target ->
        assumeTrue("unix" in source.fileSystem.supportedFileAttributeViews())
        val alias = Files.createLink(source.resolveSibling("alias.db"), source)
        assertFails { copyClosedLibrary(alias, target) }
        assertTrue(target.emptyParent())
        assertTrue(Files.isSameFile(source, alias))
    }

    @Test
    fun refusesSymlinksAndRetainsOutsideFiles() = folders { source, target ->
        val outside = Files.write(source.parent.resolve("outside"), byteArrayOf(84))
        val originals = Files.createDirectories(source.originals())
        try {
            Files.createSymbolicLink(originals.resolve("link"), outside)
        } catch (_: FileSystemException) {
            assumeTrue("Symbolic links unavailable", false)
        }
        assertFails { copyClosedLibrary(source, target) }
        assertTrue(target.emptyParent())
        assertContentEquals(byteArrayOf(84), Files.readAllBytes(outside))
    }
}
