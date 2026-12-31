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
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.delay

class ImageCachePolicyTest {
    @Test
    fun pinnedDownloadsMustBeFreshAndAllowReuseOffline() {
        for (directive in listOf("public, must-revalidate", "no-cache", "no-store", "max-age=0")) {
            assertFails { imageExpiry(headersOf("Cache-Control", directive), retainOffline = true) }
        }
        val now = artworkNow()
        assertEquals(now + 60_000, imageExpiry(headersOf("Cache-Control", "public, max-age=60"), now, true))
    }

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
    fun aSavedImageOutlivesThePreviewDeadline() = runBlocking {
        val folder = Files.createTempDirectory("expiry")
        val library = openMediaLibrary(folder.resolve("test.db"))
        try {
            val ref = MediaRef(MediaKind.MOVIE, library.movies.addMovie("Film", null, null, null))
            val image = Artwork(ArtworkSource.URL, "https://example.org/title.png", 1, 1, byteArrayOf(1))
            val store = library.enrichment
            val deadline = artworkNow() + 1500
            store.setArtwork(ref, image.copy(expiresAtMillis = deadline))
            delay((deadline - artworkNow()).coerceAtLeast(0) + 20)
            assertContentEquals(image.bytes, store.artwork(ref).first()?.bytes)
            store.clearCache()
            assertNull(store.artwork(ref).first()?.bytes)
            assertEquals(image.url, store.artwork(ref).first()?.url)
            assertEquals(0L, store.artworkUsage().downloads)
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun reopenRetainsBothSizesAndStaleConsentCannotReplaceAnOriginal() = runBlocking {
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
                assertEquals(ArtworkUsage(bytes.size.toLong(), bytes.size.toLong(), bytes.size.toLong()), store.artworkUsage())
                assertContentEquals(bytes, store.thumbnail(ref) { error("Already rendered") }.first()?.bytes)
                store.clearCache()
                assertEquals(ArtworkUsage(bytes.size.toLong(), 0, 0), store.artworkUsage())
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
