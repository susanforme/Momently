package app.momently.data.vault

import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class OriginalTransferTest {
    private fun image(color: Int) = ByteArrayOutputStream().apply {
        val bitmap = BufferedImage(12, 9, BufferedImage.TYPE_INT_RGB)
        bitmap.setRGB(0, 0, color)
        ImageIO.write(bitmap, "png", this)
    }.toByteArray()

    @Test fun manualAdditionsOnlySkipPrivateDigestsAndNeverOverwriteNewLocalSelections() = runBlocking {
        val dir = Files.createTempDirectory("original-exchange")
        val a = openMediaLibrary(dir.resolve("a.db"))
        val b = openMediaLibrary(dir.resolve("b.db"))
        val location = dir.resolve("shared").toString()
        val settings = VaultSettings(location = location, password = "Private test vault")
        val upload = a.backup.vault as OriginalExchange
        val pull = b.backup.vault as OriginalExchange
        try {
            val game = MediaRef(MediaKind.GAME, a.games.saveGame(null, GameDraft("Secret game")))
            val film = MediaRef(MediaKind.MOVIE, a.movies.addMovie("Film", null, null, null))
            val private = image(1)
            val public = image(2)
            a.enrichment.setArtwork(game, inspectArtwork(private))
            a.enrichment.setArtwork(film, inspectArtwork(public))
            val screenshot = a.screenshots.add(ScreenshotDraft(game.id, "sensitive.png"), private)
            for (device in listOf(a, b)) checkNotNull(device.backup.vault).sync(settings).confirm(emptySet())
            assertNull(b.enrichment.artwork(film).first())
            assertFalse(dir.resolve("shared/momently-v1/images").toFile().exists())
            assertFailsWith<IllegalArgumentException> {
                upload.reviewOriginals(VaultSettings(location = location, encrypted = false))
            }
            val skipped = upload.reviewOriginals(settings)
            assertEquals(listOf("Film"), skipped.changes.map { it.title })
            assertTrue(pull.reviewOriginals(settings).changes.isEmpty())
            skipped.confirm(emptySet())
            val pointer = dir.resolve("shared/momently-v1/images")
            val version = Files.readAllBytes(pointer)
            val stale = pull.reviewOriginals(settings)
            b.enrichment.setArtwork(film, inspectArtwork(image(3)))
            assertFailsWith<VaultChanged> { stale.confirm(emptySet()) }
            assertContentEquals(image(3), b.enrichment.artwork(film).first()?.bytes)
            b.enrichment.removeArtwork(film)
            pull.reviewOriginals(settings).confirm(emptySet())
            assertContentEquals(public, b.enrichment.artwork(film).first()?.bytes)
            assertNull(b.enrichment.artwork(game).first())
            assertTrue(b.screenshots.list().first().isEmpty())
            a.screenshots.remove(setOf(screenshot.id))
            assertTrue(upload.reviewOriginals(settings).changes.isEmpty())
            assertTrue(pull.reviewOriginals(settings).changes.isEmpty())
            a.screenshots.purge(setOf(screenshot.id))
            assertTrue(upload.reviewOriginals(settings).changes.isEmpty())
            assertEquals(1, a.backup.preview(a.backup.exportJson(true)).originals)
            val legacy = image(4)
            a.enrichment.setArtwork(game, inspectArtwork(legacy), ArtworkRole.SCREENSHOT)
            a.enrichment.setArtwork(game, inspectArtwork(legacy))
            assertEquals(1, a.backup.preview(a.backup.exportJson(true)).originals)
            a.enrichment.removeArtwork(game, ArtworkRole.SCREENSHOT)
            assertTrue(upload.reviewOriginals(settings).changes.isEmpty())
            assertContentEquals(version, Files.readAllBytes(pointer))
        } finally {
            a.close()
            b.close()
            dir.toFile().deleteRecursively()
        }
    }
}
