package app.momently

import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking

class ThumbnailRecoveryTest {
    private fun image(width: Int): Artwork = inspectArtwork(ByteArrayOutputStream().apply {
        ImageIO.write(BufferedImage(width, 12, BufferedImage.TYPE_INT_RGB), "png", this)
    }.toByteArray())

    private fun withCorruptPreview(action: suspend EnrichmentStore.(MediaRef, Artwork, Artwork) -> Unit) = runBlocking {
        val folder = Files.createTempDirectory("momently-preview-recovery")
        val library = openMediaLibrary(folder.resolve("library.db"))
        try {
            val ref = MediaRef(MediaKind.MOVIE, library.movies.addMovie("Shore", null, null, null))
            val original = image(18)
            val store = library.enrichment
            store.setArtwork(ref, original)
            // Keep the full IHDR including its checksum but remove all pixel data.
            val truncated = checkNotNull(original.bytes).copyOf(33)
            store.thumbnail(ref) { truncated }.first()
            val damaged = assertNotNull(store.thumbnail(ref) { error("Must hit the cache") }.first())
            assertEquals(18, damaged.width)
            assertContentEquals(truncated, damaged.bytes)
            store.action(ref, original, damaged)
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun rebuildsAnUndecodablePreviewOnceAndReusesTheResult() = withCorruptPreview { ref, original, damaged ->
        assertEquals(18, decodeShelfThumbnail(ref, damaged)?.width)
        val cached = assertNotNull(thumbnail(ref) { error("Repaired preview was not cached") }.first())
        assertEquals(18, cached.thumbnail()?.width)
        assertContentEquals(original.bytes, artwork(ref).first()?.bytes)
    }

    @Test
    fun refreshUsesTheCurrentSelectionAndNeverReinstatesRemovedArtwork() = withCorruptPreview { ref, _, damaged ->
        setArtwork(ref, image(23))
        assertEquals(23, decodeShelfThumbnail(ref, damaged)?.width)
        val regenerated = thumbnail(ref, refresh = true) { source ->
            removeArtwork(ref)
            source.previewBytes()
        }.first()
        assertNull(regenerated)
        assertNull(decodeShelfThumbnail(ref, damaged))
        assertNull(artwork(ref).first())
    }

    @Test
    fun cancellationDuringRepairIsPropagatedAndNotRetried() = withCorruptPreview { ref, _, damaged ->
        var calls = 0
        val cancelled = object : EnrichmentStore by this {
            override fun thumbnail(ref: MediaRef, refresh: Boolean, render: suspend (Artwork) -> ByteArray) =
                flow<Artwork?> {
                    assertTrue(refresh)
                    calls++
                    throw CancellationException("Cancelled")
                }
        }
        assertFailsWith<CancellationException> { cancelled.decodeShelfThumbnail(ref, damaged) }
        assertEquals(1, calls)
    }
}
