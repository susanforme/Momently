package app.momently.data

import app.momently.media.*
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipInputStream
import javax.imageio.ImageIO
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

class CompleteArchiveTest {
    private class Input(bytes: ByteArray) : ArchiveInput {
        val data = DataInputStream(bytes.inputStream())
        override fun readFully(bytes: ByteArray) = data.readFully(bytes)
        override fun exhausted() = data.read() < 0
        override fun close() = data.close()
    }

    private val image = ByteArrayOutputStream().apply {
        ImageIO.write(BufferedImage(20, 30, BufferedImage.TYPE_INT_RGB), "png", this)
    }.toByteArray()

    private fun pair(test: suspend (MediaLibrary, MediaLibrary, Path) -> Unit) = runBlocking {
        val dir = Files.createTempDirectory("archive")
        val source = openMediaLibrary(dir.resolve("source.db"))
        val target = openMediaLibrary(dir.resolve("target.db"))
        try { test(source, target, dir) } finally {
            source.close()
            target.close()
            dir.toFile().deleteRecursively()
        }
    }

    @Test fun selectedArchiveSupportsZipReadersAndRollsBackLateCorruption() = pair { src, dst, dir ->
        val id = src.games.saveGame(null, GameDraft("CON", "PC"))
        src.games.saveGame(null, GameDraft("Excluded"))
        val ref = MediaRef(MediaKind.GAME, id)
        src.enrichment.setArtwork(ref, inspectArtwork(image))
        val draft = ScreenshotDraft(id, "my-shot.png", "A:/../B", capturedAt = "2023-02-01")
        val shot = src.screenshots.add(draft, image)
        src.screenshots.add(draft, image)
        val output = ByteArrayOutputStream()
        assertEquals(ArchiveReport(3, emptyList()), src.backup.exportComplete(setOf(ref), null, output::write))
        val bytes = output.toByteArray()
        val files = mutableMapOf<String, ByteArray>()
        ZipInputStream(bytes.inputStream()).use { zip ->
            while (true) {
                val item = zip.nextEntry ?: break
                assertNull(files.put(item.name, zip.readBytes()))
            }
        }
        assertTrue("manifest.json" in files && "records.json" in files && "checksums.sha256" in files)
        assertFalse("Excluded" in files.getValue("records.json").decodeToString())
        assertFalse(shot.relativePath in files.getValue("manifest.json").decodeToString())
        assertEquals(2, files.keys.count { it.startsWith("screenshots/_CON [") && "/2023-02/" in it })
        assertTrue(files.keys.none { ".." in it.split('/') || ':' in it || it.startsWith('/') })
        var document = bytes
        val preview = dst.backup.reviewComplete(null) { Input(document) }
        assertEquals(3, preview.summary.originals)
        assertTrue(dst.games.games.first().isEmpty())
        document = bytes.copyOf(bytes.size - 1)
        assertFails { preview.confirm() }
        assertTrue(dst.games.games.first().isEmpty())
        assertTrue(dst.screenshots.list().first().isEmpty())
        assertFalse(dir.resolve("target.db.originals").toFile().walkTopDown().any { it.isFile })
        document = bytes
        val clean = dst.backup.reviewComplete(null) { Input(document) }
        assertEquals(clean.summary, clean.confirm())
        assertEquals(id, dst.games.games.first().single().id)
        assertEquals(2, dst.screenshots.list().first().size)
        assertContentEquals(image, dst.screenshots.read(shot.id))
        assertContentEquals(image, dst.enrichment.artwork(ref).first()?.bytes)
        assertFailsWith<LibraryNotEmptyException> { clean.confirm() }
    }

    @Test fun scheduledArchiveWithoutArtworkRestoresOnlyRecords() = pair { src, dst, _ ->
        val id = src.games.saveGame(null, GameDraft("Retained"))
        val ref = MediaRef(MediaKind.GAME, id)
        src.enrichment.setArtwork(ref, inspectArtwork(image))
        src.screenshots.add(ScreenshotDraft(id, "personal.png"), image)
        val output = ByteArrayOutputStream()
        val password = "local archive passphrase"
        assertEquals(ArchiveReport(0, emptyList()), src.backup.exportComplete(null, password, false, output::write))
        val bytes = output.toByteArray()
        val review = dst.backup.reviewComplete(password) { Input(bytes) }
        assertEquals(0, review.summary.originals)
        review.confirm()
        assertEquals(id, dst.games.games.first().single().id)
        assertTrue(dst.screenshots.list().first().isEmpty())
        assertNull(dst.enrichment.artwork(ref).first())
    }

    @Test fun encryptedArchiveHidesNamesAndRestoresMovieCutsAndIndependentAlbums() = pair { src, dst, _ ->
        val id = src.games.saveGame(null, GameDraft("Secret game"))
        val shot = src.screenshots.add(ScreenshotDraft(id, "private.png"), image)
        val artist = src.music.saveArtist(null, ArtistDraft("Echo"))
        val other = src.music.saveArtist(null, ArtistDraft("Echo"))
        val album = src.music.saveAlbum(null, AlbumDraft("Water", artist, "LP", 13, true))
        src.music.saveAlbum(null, AlbumDraft("Water", artist, "Remaster"))
        src.music.saveAlbum(null, AlbumDraft("Water", other))
        val day = LocalDate(2025, 1, 1)
        val event = src.music.saveAlbumListen(album, null, day, "One")
        val film = src.movies.addMovie("Private cut", null, 18, null)
        val edition = src.movies.saveEdition(film, null, EditionDraft("Cinema", 90, "/local/path.mkv"))
        src.movies.addEditionWatch(film, edition, WatchDraft(day))
        assertFalse("/local/path.mkv" in src.backup.exportJson())
        val password = "archive password"
        val output = ByteArrayOutputStream()
        src.backup.exportComplete(null, password, output::write)
        val bytes = output.toByteArray()
        for (secret in listOf("Secret game", "private.png", "Private cut", shot.sha256, shot.id)) {
            assertFalse(secret in bytes.decodeToString())
        }
        assertFailsWith<VaultLocked> { dst.backup.reviewComplete(null) { Input(bytes) } }
        assertFails { dst.backup.reviewComplete("Wrong password") { Input(bytes) } }
        dst.backup.reviewComplete(password) { Input(bytes) }.confirm()
        assertEquals(2, dst.music.artists.first().size)
        assertEquals(3, dst.music.albums.first().size)
        assertEquals(event, dst.music.albums.first().single { it.id == album }.listens.single().id)
        assertEquals(edition, dst.movies.entries.first().single().watches.single().editionId)
        assertNull(dst.movies.entries.first().single().editions.single().details.fileRef)
        assertEquals(src.backup.exportJson(), dst.backup.exportJson())
        assertContentEquals(image, dst.screenshots.read(shot.id))
    }

    @Test fun missingOriginalIsReportedAndNeverReplacedWithAnEmptyFile() = pair { src, dst, dir ->
        val id = src.games.saveGame(null, GameDraft("Private"))
        val shot = src.screenshots.add(ScreenshotDraft(id, "gone.png"), image)
        Files.delete(dir.resolve("source.db.originals").resolve(shot.relativePath))
        val output = ByteArrayOutputStream()
        val report = src.backup.exportComplete(null, null, output::write)
        assertEquals(0, report.originals)
        assertTrue(report.omissions.single().contains(shot.id))
        val plan = dst.backup.reviewComplete(null) { Input(output.toByteArray()) }
        assertEquals(1, plan.summary.omitted)
        plan.confirm()
        assertTrue(dst.screenshots.list().first().isEmpty())
    }
}
