package app.momently

import app.momently.media.MAX_ARTWORK_BYTES
import app.momently.media.MAX_BACKUP_BYTES
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.RandomAccessFile
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking

internal object NoDocuments : BackupFiles, FontFiles by NoFontFiles {
    override suspend fun saveImage(bytes: ByteArray): Boolean = error("Unexpected image export")
    override suspend fun openImage(): ByteArray? = error("Unexpected image picker")
    override suspend fun save(text: String, format: ExportFormat): Boolean = error("Unexpected document save")
    override suspend fun open(): String? = error("Unexpected document open")
}

class DesktopBackupFilesTest {
    private fun original(extension: String): ByteArray = ByteArrayOutputStream().use { output ->
        check(ImageIO.write(BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB), extension, output))
        output.toByteArray()
    }

    @Test
    fun workbookIsSavedAsBinaryWithNoOverwriteAndSeparateCancellation() = runBlocking {
        val folder = Files.createTempDirectory("momently-sheet")
        try {
            val bytes = byteArrayOf(80, 75, 3, 4, 0, -1, -128)
            val copy = bytes.copyOf()
            val file = folder.resolve("Momently.xlsx")
            assertEquals("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", ExportFormat.XLSX.mimeType)
            assertFalse(saveDesktopWorkbook(bytes) { null })
            assertTrue(saveDesktopWorkbook(bytes) {
                assertEquals("xlsx", it)
                bytes.fill(0)
                file
            })
            assertContentEquals(copy, Files.readAllBytes(file))
            assertFailsWith<FileAlreadyExistsException> { saveDesktopWorkbook(bytes) { file } }
            assertFailsWith<IllegalArgumentException> {
                saveDesktopWorkbook(ByteArray(0)) { fail("Invalid input should not open the picker") }
            }
            assertContentEquals(copy, Files.readAllBytes(file))
        } finally {
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun exportsTheValidatedOriginalWithoutReencodingOrOverwriting() = runBlocking {
        val directory = Files.createTempDirectory("momently-original")
        try {
            for (extension in listOf("png", "jpg")) {
                val expected = original(extension)
                val input = expected.copyOf()
                val target = directory.resolve("原图.$extension")
                assertTrue(saveDesktopOriginal(input) { suggested ->
                    assertEquals(extension, suggested)
                    input.fill(0) // Simulate the caller releasing the source while the picker is open.
                    target
                })
                assertContentEquals(expected, Files.readAllBytes(target))
                assertFailsWith<FileAlreadyExistsException> { saveDesktopOriginal(expected) { target } }
                assertContentEquals(expected, Files.readAllBytes(target))
            }
            assertEquals(2L, Files.list(directory).use { it.count() })
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun cancellationIsDistinctFromInvalidOrOversizedArtwork() = runBlocking {
        assertFalse(saveDesktopOriginal(original("png")) { null })
        for (bytes in listOf(ByteArray(32), ByteArray(MAX_ARTWORK_BYTES + 1))) {
            assertFailsWith<IllegalArgumentException> {
                saveDesktopOriginal(bytes) { fail("Invalid input should not open the picker") }
            }
        }
    }

    @Test
    fun fontSurvivesRestartAndInterruptedReplacementAndCanBeRemovedTwice() {
        val directory = Files.createTempDirectory("momently-font")
        try {
            val folder = directory.resolve("appearance")
            val font = DesktopFontFile(folder)
            assertNull(font.read())
            assertFalse(Files.exists(folder))
            val first = byteArrayOf(0, 1, 2, 3)
            val second = byteArrayOf(4, 5, 6, 7)
            font.replace(first)
            assertContentEquals(first, DesktopFontFile(folder).read())
            assertFailsWith<CancellationException> {
                font.replace(second) {
                    assertContentEquals(first, font.read())
                    throw CancellationException()
                }
            }
            assertFailsWith<IllegalArgumentException> { font.replace(ByteArray(0)) }
            assertContentEquals(first, font.read())
            assertEquals(1L, Files.list(folder).use { it.count() })
            font.replace(second)
            assertContentEquals(second, DesktopFontFile(folder).read())
            font.remove()
            font.remove()
            assertNull(font.read())
            assertEquals(0L, Files.list(folder).use { it.count() })
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun oversizedPrivateFontIsRejectedBeforeReadingAndRemainsRemovable() {
        val directory = Files.createTempDirectory("momently-large-font")
        try {
            val font = DesktopFontFile(directory)
            font.replace(byteArrayOf(1))
            val file = Files.list(directory).use { it.findFirst().get() }
            RandomAccessFile(file.toFile(), "rw").use { it.setLength(MAX_FONT_BYTES + 1L) }
            assertFailsWith<IllegalArgumentException> { font.read() }
            font.remove()
            assertNull(font.read())
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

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
