package app.momently.data

import app.momently.media.GameDraft
import java.io.DataInputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import kotlin.test.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking

class RollingBackupsTest {
    @Test
    fun prefersDocumentsAndSkipsUnusableDestinations() {
        val home = Files.createTempDirectory("local-settings")
        try {
            val docs = home.resolve("Documents")
            assertEquals(docs.resolve("Momently/Backups"), backupFolder(docs, home))
            assertFalse(Files.exists(docs))
            Files.createFile(docs)
            assertEquals(home.resolve("Momently/Backups"), backupFolder(docs, home))
        } finally {
            home.toFile().deleteRecursively()
        }
    }

    @Test
    fun rotatesOnlyVerifiedBackupsForThisLibraryAndCanOpenEncryptedOutput() = runBlocking {
        val root = Files.createTempDirectory("rolling")
        val db = root.resolve("journal.db")
        val source = openMediaLibrary(db)
        val target = openMediaLibrary(root.resolve("empty.db"))
        val directory = Files.createDirectory(root.resolve("Backups"))
        val backups = RollingBackups(directory, db)
        fun paths(): Set<Path> = Files.newDirectoryStream(directory).use { it.toSet() }
        try {
            source.games.saveGame(null, GameDraft("Adventure"))
            val manual = Files.createFile(directory.resolve("Momently-manual.zip"))
            RollingBackups(directory, root.resolve("other.db")).save { source.backup.exportComplete(null, null, it) }
            val untouched = paths()
            val created = mutableListOf<Path>()
            val secret = "encrypted-test"
            repeat(7) { index ->
                val before = paths()
                backups.save { source.backup.exportComplete(null, secret.takeIf { index == 6 }, it) }
                val file = (paths() - before).single()
                Files.setLastModifiedTime(file, FileTime.fromMillis(index * 1000L))
                created.add(file)
                assertEquals(untouched + created.takeLast(5), paths())
            }
            val scheduled = RollingBackups(directory, db, scheduled = true)
            val quick = paths()
            repeat(4) {
                scheduled.save(3) { source.backup.exportComplete(null, null, false, it) }
            }
            assertTrue(paths().containsAll(quick))
            assertEquals(3, (paths() - quick).size)
            val expected = paths()
            val intact = Files.readAllBytes(created.last())
            val firstContent = 30 + "format".length
            intact[firstContent] = (intact[firstContent].toInt() xor 1).toByte()
            assertFailsWith<IllegalStateException> { backups.save { it(intact); ArchiveReport(0, emptyList()) } }
            assertTrue(manual in expected)
            assertFailsWith<CancellationException> { backups.save { it(byteArrayOf(1)); throw CancellationException() } }
            assertFailsWith<IllegalStateException> {
                backups.save { source.backup.exportComplete(null, null, it).copy(omissions = listOf("unavailable/x")) }
            }
            assertFailsWith<java.util.zip.ZipException> {
                backups.save { it(byteArrayOf(1)); ArchiveReport(0, emptyList()) }
            }
            assertEquals(expected, paths())
            val review = target.backup.reviewComplete(secret) {
                object : ArchiveInput {
                    val stream = DataInputStream(Files.newInputStream(created.last()))
                    override fun readFully(bytes: ByteArray) = stream.readFully(bytes)
                    override fun exhausted() = stream.read() == -1
                    override fun close() = stream.close()
                }
            }
            assertTrue(review.summary.canRestore)
        } finally {
            source.close()
            target.close()
            root.toFile().deleteRecursively()
        }
    }
}
