package app.momently.data

import app.momently.media.*
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import javax.imageio.ImageIO
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class OriginalIntegrityTest {
    private fun image(color: Int) = ByteArrayOutputStream().apply {
        val bitmap = BufferedImage(23, 19, BufferedImage.TYPE_INT_RGB)
        bitmap.setRGB(5, 4, color)
        ImageIO.write(bitmap, "png", this)
    }.toByteArray()

    private fun database(test: suspend MediaLibrary.(Path) -> Unit) = runBlocking {
        val root = Files.createTempDirectory("momently-integrity")
        val library = openMediaLibrary(root.resolve("journal.db"))
        try {
            library.test(root)
        } finally {
            library.close()
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun sameSizeDamageBlocksOnlyArtExportAndKeepsTheLinkUntilReplaced() = database { root ->
        val ref = MediaRef(MediaKind.MOVIE, movies.addMovie("Harbor", null, null, null))
        val bytes = image(0x446677)
        val role = ArtworkRole.LOGO
        enrichment.setArtwork(ref, inspectArtwork(bytes), role)
        val file = Files.list(root.resolve("journal.db.originals")).use { it.findFirst().get() }
        val damaged = bytes.copyOf().also { it[it.lastIndex] = 0 }
        assertFalse(bytes.contentEquals(damaged))
        Files.write(file, damaged)
        assertTrue(enrichment.artworkUsage().unavailable.isEmpty())
        val missing = enrichment.artworkUsage(verifyOriginals = true).unavailable.single()
        assertEquals(UnavailableOriginal(ref, "Harbor", role, false), missing)
        val current = assertNotNull(enrichment.artwork(ref, role).first())
        assertEquals(ArtworkSource.FILE, current.source)
        assertNull(current.bytes)
        val failure = assertFailsWith<OriginalUnavailableException> { backup.exportJson(true) }
        assertEquals(ref, failure.ref)
        assertEquals(role, failure.role)
        assertFalse(failure.toString().contains("Harbor"))
        assertEquals(1, backup.preview(backup.exportJson()).movies)
        enrichment.clearCache()
        assertContentEquals(damaged, Files.readAllBytes(file))
        enrichment.setArtwork(ref, inspectArtwork(bytes), role)
        assertTrue(enrichment.artworkUsage(true).unavailable.isEmpty())
        assertEquals(1, backup.preview(backup.exportJson(true)).originals)
        enrichment.removeArtwork(ref, role)
        DriverManager.getConnection("jdbc:sqlite:" + root.resolve("journal.db")).use { db ->
            db.createStatement().use { statement ->
                val rows = statement.executeQuery("SELECT count(*) FROM original_integrity")
                assertTrue(rows.next())
                assertEquals(0, rows.getInt(1))
            }
        }
    }

    @Test
    fun rejectsSubstitutionBeforeWritingAndWarnsForUnsignedLegacyOriginals() = database { root ->
        val ref = MediaRef(MediaKind.MUSIC, music.addSong(SongDraft("Sky", "Rain")))
        val original = image(12)
        enrichment.setArtwork(ref, inspectArtwork(original))
        val json = backup.exportJson(true)
        val hash = original.originalDigest()
        assertTrue(json.contains(hash))
        val withoutDigest = json.replace(",\"sha256\":\"$hash\"", "")
        assertNotEquals(json, withoutDigest)
        val legacy = withoutDigest.replace("\"version\":2", "\"version\":1")
        val substituted = json.replace(java.util.Base64.getEncoder().encodeToString(original),
            java.util.Base64.getEncoder().encodeToString(image(99)))
        assertNotEquals(json, substituted)
        val restored = openMediaLibrary(root.resolve("another.db"))
        try {
            for (bad in listOf(substituted, withoutDigest)) {
                assertFailsWith<IllegalArgumentException> { restored.backup.preview(bad) }
                assertFailsWith<IllegalArgumentException> { restored.backup.restore(bad) }
                assertTrue(restored.music.songs.first().isEmpty())
                assertEquals(0L, restored.enrichment.artworkUsage().originals)
            }
            assertFalse(restored.backup.preview(json).uncheckedOriginals)
            assertTrue(restored.backup.preview(legacy).uncheckedOriginals)
            restored.backup.restore(legacy)
            assertContentEquals(original, restored.enrichment.artwork(ref).first()?.bytes)
            assertEquals(json, restored.backup.exportJson(true))
        } finally {
            restored.close()
        }
    }
}
