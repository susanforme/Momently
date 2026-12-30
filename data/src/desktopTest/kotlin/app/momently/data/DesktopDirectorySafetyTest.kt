package app.momently.data

import java.nio.file.AccessDeniedException
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue

class DesktopDirectorySafetyTest {
    private fun sandbox(check: suspend (database: Path, target: Path) -> Unit) = runBlocking {
        val root = Files.createTempDirectory("momently-directory-safety")
        val database = Files.write(Files.createTempDirectory(root, "source").resolve("journal.db"), byteArrayOf(3, 7))
        val target = Files.createTempDirectory(root, "target")
        try {
            check(database, target)
            assertContentEquals(byteArrayOf(3, 7), Files.readAllBytes(database))
        } finally {
            // Never recurse through links, including on a failed assertion.
            Files.walk(root).use { paths ->
                paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
            }
        }
    }

    private fun link(path: Path, to: Path) {
        try {
            Files.createSymbolicLink(path, to)
        } catch (_: FileSystemException) {
            assumeTrue("Symbolic links unavailable", false)
        }
    }

    @Test
    fun rechecksRevokedAccessAndExhaustedSpaceAfterAnEarlierSuccess() = sandbox { database, target ->
        var available: Long? = 5L
        val probe = DesktopWorkingDirectory(database) { available ?: throw AccessDeniedException("target") }
        assertNull(probe.inspect(target).issue)
        available = null
        val denied = probe.inspect(target)
        assertEquals(DirectoryIssue.PERMISSION, denied.issue)
        assertNull(denied.availableBytes)
        available = 0L
        val full = probe.inspect(target)
        assertEquals(DirectoryIssue.CAPACITY, full.issue)
        assertEquals(0L, full.availableBytes)
        available = 5L
        Files.write(database.resolveSibling("journal.db-wal"), ByteArray(4))
        val changed = probe.inspect(target)
        assertEquals(6L, changed.requiredBytes)
        assertEquals(DirectoryIssue.CAPACITY, changed.issue)
        available = 6L
        assertNull(probe.inspect(target).issue)
        assertEquals(0L, Files.list(target).use { it.count() })
    }

    @Test
    fun refusesNestedDirectoryReachedThroughAnAncestorAlias() = sandbox { database, target ->
        val probe = DesktopWorkingDirectory(database) { error("Nested folders must fail before capacity lookup") }
        val nested = Files.createTempDirectory(database.parent, "child")
        val alias = target.resolve("source-link")
        link(alias, database.parent)
        assertEquals(DirectoryIssue.INVALID, probe.inspect(alias).issue)
        assertEquals(DirectoryIssue.NESTED, probe.inspect(alias.resolve(nested.fileName)).issue)
        assertEquals(DirectoryIssue.NESTED, probe.inspect(target.parent).issue)
        assertEquals(0L, Files.list(nested).use { it.count() })
    }

    @Test
    fun neverFollowsOriginalOrJournalLinksAndRecoversAfterTheyAreRemoved() = sandbox { database, target ->
        val probe = DesktopWorkingDirectory(database)
        val personal = Files.write(target.resolve("outside.png"), byteArrayOf(91, 17))
        val originals = Files.createDirectory(database.resolveSibling("journal.db.originals"))
        for (file in listOf(originals.resolve("image"), database.resolveSibling("journal.db-shm"))) {
            link(file, personal)
            assertFailsWith<IllegalStateException> { probe.inspect() }
            assertTrue(Files.isSymbolicLink(file))
            Files.delete(file)
            assertEquals(0L, probe.inspect().originalBytes)
            assertContentEquals(byteArrayOf(91, 17), Files.readAllBytes(personal))
        }
    }

    @Test
    fun replacingTheSelectedDirectoryInvalidatesThePreviousCheck() = sandbox { database, target ->
        val probe = DesktopWorkingDirectory(database) { 100L }
        assertNull(probe.inspect(target).issue)
        val existing = Files.move(target, target.resolveSibling("retained"))
        val personal = Files.write(existing.resolve("keep"), byteArrayOf(73))
        assertEquals(DirectoryIssue.INVALID, probe.inspect(target).issue)
        link(target, existing)
        assertEquals(DirectoryIssue.INVALID, probe.inspect(target).issue)
        assertEquals(DirectoryIssue.OCCUPIED, probe.inspect(existing).issue)
        assertContentEquals(byteArrayOf(73), Files.readAllBytes(personal))
    }
}
