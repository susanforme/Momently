package app.momently.data

import app.momently.media.GameDraft
import app.momently.media.Screenshot
import app.momently.media.ScreenshotDraft
import app.momently.media.screenshots
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.Random
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import javax.imageio.stream.MemoryCacheImageOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.junit.Assume.assumeTrue

class LargeScreenshotArchiveTest {
    private class FileInput(path: Path) : ArchiveInput {
        private val stream = DataInputStream(Files.newInputStream(path).buffered())
        override fun readFully(bytes: ByteArray) = stream.readFully(bytes)
        override fun exhausted() = stream.read() == -1
        override fun close() = stream.close()
    }

    private fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()

    /** A real RGB frame per asset. Limit memory to one raster, the encoder and one encoded image. */
    private suspend fun generate(save: suspend (Int, ByteArray) -> Unit) {
        val random = Random(20261230)
        val image = BufferedImage(768, 480, BufferedImage.TYPE_INT_RGB)
        val pixels = (image.raster.dataBuffer as DataBufferInt).data
        val writer = ImageIO.getImageWritersByFormatName("png").next()
        val params = writer.defaultWriteParam.apply {
            compressionMode = ImageWriteParam.MODE_EXPLICIT
            compressionQuality = 1f
        }
        val buffer = ByteArrayOutputStream(1_200_000)
        try {
            repeat(1_000) { frame ->
                for (index in pixels.indices) pixels[index] = random.nextInt()
                pixels[0] = frame
                buffer.reset()
                MemoryCacheImageOutputStream(buffer).use {
                    writer.output = it
                    writer.write(null, IIOImage(image, null, null), params)
                }
                save(frame, buffer.toByteArray())
            }
        } finally {
            writer.dispose()
        }
    }

    @Test
    fun encryptedRoundTripPreservesEveryFileAndSessionAboveOneGiB() = runBlocking {
        assumeTrue("Set MOMENTLY_LARGE_ARCHIVE=1 to use 4 GiB of temporary space", System.getenv("MOMENTLY_LARGE_ARCHIVE") == "1")
        val root = Files.createTempDirectory("momently-large-archive")
        try {
            val archive = root.resolve("encrypted.zip")
            val password = "temporary-test-password"
            val expected = mutableMapOf<String, Screenshot>()
            val source = openMediaLibrary(root.resolve("source.db"))
            try {
                for (platform in listOf("PC", "Deck")) {
                    val id = source.games.saveGame(null, GameDraft("旅行", platform))
                    source.games.logSession(id, LocalDate(2024, 10, 1), 70)
                }
                val games = source.games.games.first()
                generate { frame, bytes ->
                    val game = games[frame % games.size]
                    val draft = ScreenshotDraft(
                        game.id, "frame-$frame.png", game.details.platform, "Standard", game.sessions.single().id,
                        "2024-10-01T14:25:13", "Scene $frame",
                    )
                    val shot = source.screenshots.add(draft, bytes)
                    assertEquals(digest(bytes), shot.sha256)
                    expected[shot.id] = shot
                }
                assertEquals(1_000, expected.values.map { it.sha256 }.toSet().size)
                val total = expected.values.sumOf { it.byteCount }
                assertTrue(total > (1L shl 30))
                val report = Files.newOutputStream(archive).buffered().use { output ->
                    source.backup.exportComplete(null, password) { output.write(it) }
                }
                assertEquals(ArchiveReport(1_000, emptyList()), report)
                println("Synthetic screenshots: ${expected.size}, original bytes: $total, encrypted ZIP bytes: ${Files.size(archive)}")
            } finally {
                source.close()
            }
            val target = openMediaLibrary(root.resolve("restored.db"))
            try {
                val review = target.backup.reviewComplete(password) { FileInput(archive) }
                assertEquals(1_000, review.summary.originals)
                assertTrue(target.games.games.first().isEmpty())
                assertTrue(target.screenshots.list().first().isEmpty())
                assertEquals(review.summary, review.confirm())
                val owners = target.games.games.first().associate { it.id to it.sessions.single().id }
                assertEquals(2, owners.size)
                val restored = target.screenshots.list().first()
                assertEquals(expected.keys, restored.map { it.id }.toSet())
                for (shot in restored) {
                    val original = expected.getValue(shot.id)
                    assertEquals(original.copy(relativePath = shot.relativePath), shot)
                    assertEquals(owners.getValue(shot.draft.gameId), shot.draft.sessionId)
                    val data = checkNotNull(target.screenshots.read(shot.id))
                    assertEquals(original.sha256, digest(data))
                }
            } finally {
                target.close()
            }
        } finally {
            root.toFile().deleteRecursively()
        }
    }
}
