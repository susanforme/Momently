package app.momently.data.vault

import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class JournalRefreshTest {
    @Test
    fun unchangedChecksUseOnlyTheVersionPointer() = runBlocking {
        val paths = mutableListOf<String>()
        var pointer: ByteArray? = null
        val store = object : VaultStore {
            override suspend fun read(path: String): ByteArray? {
                paths.add(path)
                return if (path == "sync") pointer else null
            }
            override suspend fun write(path: String, bytes: ByteArray, expected: ByteArray?) = error("Read only")
        }
        val versions = Versions.open(store, VaultSettings(encrypted = false), "sync")
        paths.clear()
        assertFalse(versions.versionChanged())
        pointer = ByteArray(64)
        assertTrue(versions.versionChanged())
        assertEquals(listOf("sync", "sync"), paths)
    }

    @Test
    fun aNewRemoteRevisionRefreshesConflictsWithoutApplyingOrPublishing() = runBlocking {
        val root = Files.createTempDirectory("journal-refresh")
        val first = openMediaLibrary(root.resolve("a.db"))
        val second = openMediaLibrary(root.resolve("b.db"))
        try {
            val folder = root.resolve("shared")
            val settings = VaultSettings(location = folder.toString(), encrypted = false)
            val a = checkNotNull(first.backup.vault)
            val b = checkNotNull(second.backup.vault)
            val id = first.movies.addMovie("Film", null, 10, null)
            a.sync(settings).confirm(emptySet())
            b.sync(settings).confirm(emptySet())
            second.movies.setRating(id, 15)
            val old = b.sync(settings)
            val check = checkNotNull(old.refresh)
            assertNull(check())
            first.movies.setRating(id, 18)
            a.sync(settings).confirm(emptySet())
            fun snapshot() = folder.toFile().walkTopDown().filter { it.isFile }
                .associate { it.name to it.readBytes().digest() }
            val before = snapshot()
            val updated = assertNotNull(check())
            assertEquals("rating", updated.conflicts.single().field)
            assertEquals("9.0", updated.conflicts.single().remote)
            assertNull(checkNotNull(updated.refresh).invoke())
            assertEquals(before, snapshot())
            assertEquals(15, second.movies.entries.first().single().rating)
            assertFailsWith<VaultChanged> { old.confirm(emptySet()) }
            updated.confirm(setOf(updated.conflicts.single().key))
            assertEquals(18, second.movies.entries.first().single().rating)
        } finally {
            first.close()
            second.close()
            root.toFile().deleteRecursively()
        }
    }
}
