package app.momently

import app.momently.media.ArtworkSource
import app.momently.media.MAX_ARTWORK_BYTES
import app.momently.media.inspectArtwork
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlinx.coroutines.runBlocking

class ArtworkInspectionTest {
    private fun encode(format: String): ByteArray {
        val image = BufferedImage(13, 7, BufferedImage.TYPE_INT_RGB)
        val output = ByteArrayOutputStream()
        check(ImageIO.write(image, format, output))
        return output.toByteArray()
    }

    @Test
    fun readsRealPngAndJpegDimensionsWithoutChangingSourceOrPayload() {
        val png = encode("png")
        val file = inspectArtwork(png)
        assertEquals(13 to 7, file.width to file.height)
        assertEquals(ArtworkSource.FILE, file.source)
        assertNull(file.url)
        assertContentEquals(png, file.bytes)

        val jpeg = encode("jpeg")
        val url = "https://images.example.org/cover.jpg"
        val remote = inspectArtwork(jpeg, ArtworkSource.URL, url)
        assertEquals(13 to 7, remote.width to remote.height)
        assertEquals(ArtworkSource.URL, remote.source)
        assertEquals(url, remote.url)
        assertContentEquals(jpeg, remote.bytes)
    }

    @Test
    fun sharesOneDecodedBitmapForPreviewAndReopenedBytes() = runBlocking {
        val decoder = CoverDecoder()
        val bytes = encode("png")
        val preview = decoder.decode(inspectArtwork(bytes))
        assertSame(preview, decoder.decode(inspectArtwork(bytes.copyOf())))
        assertFailsWith<IllegalArgumentException> {
            decoder.decode(inspectArtwork(bytes).copy(width = 7))
        }
        Unit
    }

    @Test
    fun rejectsTruncatedOrMalformedHeadersAndOversizedPayloads() {
        val png = encode("png")
        val jpeg = encode("jpeg")
        for (bad in listOf(
            ByteArray(24),
            png.copyOf(23),
            png.copyOf().apply { this[12] = 0 },
            png.copyOf(MAX_ARTWORK_BYTES + 1),
            jpeg.copyOf(24),
            jpeg.copyOf().apply { ByteBuffer.wrap(this).putShort(4, 1) },
            jpeg.copyOf().apply { ByteBuffer.wrap(this).putShort(4, -1) },
        )) {
            assertFailsWith<IllegalArgumentException> { inspectArtwork(bad) }
        }
    }

    @Test
    fun rejectsInvalidDimensionsAndExcessivePixelCountsBeforeDecoding() {
        val png = encode("png")
        val jpeg = encode("jpeg")
        val frame = (0 until jpeg.lastIndex).first {
            jpeg[it] == 0xff.toByte() && (jpeg[it + 1].toInt() and 0xff) in 0xc0..0xc2
        }
        for ((width, height) in listOf(0 to 7, 13 to 0, 4097 to 1, 1 to 4097, 4000 to 2001)) {
            ByteBuffer.wrap(png).putInt(16, width).putInt(20, height)
            ByteBuffer.wrap(jpeg).putShort(frame + 5, height.toShort()).putShort(frame + 7, width.toShort())
            assertFailsWith<IllegalArgumentException> { inspectArtwork(png) }
            assertFailsWith<IllegalArgumentException> { inspectArtwork(jpeg) }
        }
    }
}
