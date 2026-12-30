package app.momently

import app.momently.media.MAX_BACKUP_BYTES
import java.io.RandomAccessFile
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.CancellationException

internal object NoDocuments : BackupFiles {
    override suspend fun openImage(): ByteArray? = error("Unexpected image picker")
    override suspend fun save(text: String, format: ExportFormat): Boolean = error("Unexpected document save")
    override suspend fun open(): String? = error("Unexpected document open")
}

class DesktopBackupFilesTest {
    @Test
    fun verifiesUnicodeAndNeverOverwritesAnExistingFile() {
        val directory = Files.createTempDirectory("momently-documents")
        try {
            val file = directory.resolve("记录.json")
            val json = """{"title":"远岸 🌊"}"""
            writeBackup(file, json)
            assertEquals(json, readBackup(file))
            assertFailsWith<FileAlreadyExistsException> { writeBackup(file, "{}") }
            assertEquals(json, readBackup(file))
            assertEquals(1L, Files.list(directory).use { it.count() })
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun aCancelledExportRemovesThePartialFileWithoutPublishingIt() {
        val directory = Files.createTempDirectory("momently-cancel")
        try {
            val target = directory.resolve("export.csv")
            assertFailsWith<CancellationException> {
                writeBackup(target, "title,year") { throw CancellationException() }
            }
            assertFalse(Files.exists(target))
            assertEquals(0L, Files.list(directory).use { it.count() })
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun rejectsMalformedUtf8AndOversizedFiles() {
        val file = Files.createTempFile("momently-invalid", ".json")
        try {
            Files.write(file, byteArrayOf(0xC3.toByte(), 0x28))
            assertFailsWith<java.nio.charset.CharacterCodingException> { readBackup(file) }
            RandomAccessFile(file.toFile(), "rw").use { it.setLength(MAX_BACKUP_BYTES + 1L) }
            assertFailsWith<IllegalArgumentException> { readBackup(file) }
        } finally {
            Files.deleteIfExists(file)
        }
    }
}
