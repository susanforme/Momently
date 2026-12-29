package app.momently.data

import app.momently.media.*
import io.ktor.http.*
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.sql.DriverManager
import javax.imageio.ImageIO
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class ImageCachePolicyTest {
    @Test
    fun deadlinesRespectAgeExpiryAndLocalCap() {
        val now = 1445412480000L
        assertEquals(now + MAX_CACHE_MILLIS, imageExpiry(Headers.Empty, now))
        assertEquals(now + MAX_CACHE_MILLIS, imageExpiry(headersOf("Cache-Control", "max-age=9999999"), now))
        assertEquals(now + 40_000, imageExpiry(headers {
            append("Cache-Control", "private, max-age=\"60\"")
            append("Age", "20")
        }, now))
        assertEquals(now + 60_000, imageExpiry(headersOf("Expires", "Wed, 21 Oct 2015 07:29:00 GMT"), now))
        for (directive in listOf("private, NO-store", "no-cache", "no-transform", "max-age=0",
            "max-age=abc", "max-age=20,max-age=40")) {
            assertFails { imageExpiry(headersOf("Cache-Control", directive), now) }
        }
        assertFails { imageExpiry(headersOf("Expires", "Wed, 21 Oct 2015 07:27:00 GMT"), now) }
    }

    @Test
    fun anOpenViewStopsShowingExpiredBytesWithoutRefetching() = runBlocking {
        val folder = Files.createTempDirectory("expiry")
        val library = openMediaLibrary(folder.resolve("test.db"))
        try {
            val ref = MediaRef(MediaKind.MOVIE, library.movies.addMovie("Film", null, null, null))
            val image = Artwork(ArtworkSource.URL, "https://example.org/title.png", 1, 1, byteArrayOf(1))
            val store = library.enrichment
            store.setArtwork(ref, image.copy(expiresAtMillis = artworkNow() + 1500))
            val events = withTimeout(10_000) { store.artwork(ref).take(2).toList() }
            assertNotNull(events.first()?.bytes)
            assertNull(events.last()?.bytes)
            assertEquals(image.url, events.last()?.url)
            assertEquals(0L, store.artworkUsage().downloads)
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun reopenExpiresBothSizesAndStaleConsentCannotReplaceAnOriginal() = runBlocking {
        val folder = Files.createTempDirectory("expiry")
        val path = folder.resolve("test.db")
        try {
            val library = openMediaLibrary(path)
            val bytes = ByteArrayOutputStream().apply {
                ImageIO.write(BufferedImage(2, 2, 1), "png", this)
            }.toByteArray()
            val image = Artwork(ArtworkSource.URL, "https://example.org/title.png", 2, 2, bytes)
            val ref = try {
                val ref = MediaRef(MediaKind.MOVIE, library.movies.addMovie("Film", null, null, null))
                library.enrichment.setArtwork(ref, image)
                library.enrichment.thumbnail(ref) { bytes }.first()
                library.enrichment.setArtwork(ref, Artwork(ArtworkSource.FILE, null, 2, 2, bytes), ArtworkRole.LOGO)
                assertFailsWith<IllegalArgumentException> {
                    library.enrichment.setArtwork(ref, image.copy(expiresAtMillis = 1), ArtworkRole.LOGO)
                }
                assertEquals(bytes.size.toLong(), library.enrichment.artworkUsage().thumbnails)
                ref
            } finally {
                library.close()
            }
            DriverManager.getConnection("jdbc:sqlite:$path").use { connection ->
                connection.createStatement().use { it.execute("UPDATE artwork_cache SET expires_at = 1") }
            }
            val reopened = openMediaLibrary(path)
            try {
                val store = reopened.enrichment
                assertEquals(ArtworkUsage(bytes.size.toLong(), 0, 0), store.artworkUsage())
                assertNull(store.thumbnail(ref) { error("Never render expired artwork") }.first())
                assertEquals(image.url, store.artwork(ref).first()?.url)
                assertContentEquals(bytes, store.artwork(ref, ArtworkRole.LOGO).first()?.bytes)
            } finally {
                reopened.close()
            }
        } finally {
            folder.toFile().deleteRecursively()
        }
    }
}
