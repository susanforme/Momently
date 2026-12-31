package app.momently.data

import app.momently.media.*
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import javax.imageio.ImageIO
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class ArtworkAvailabilityTest {
    private val bytes = ByteArrayOutputStream().apply {
        ImageIO.write(BufferedImage(12, 16, BufferedImage.TYPE_INT_RGB), "png", this)
    }.toByteArray()

    private fun withFolder(block: suspend (Path) -> Unit) = runBlocking {
        val folder = Files.createTempDirectory("momently-originals")
        try {
            block(folder)
        } finally {
            // Files.walk does not traverse any symlink left behind by a test.
            Files.walk(folder).use { it.sorted(Comparator.reverseOrder()).forEach { path -> Files.deleteIfExists(path) } }
        }
    }

    private suspend fun <T> Path.useLibrary(block: suspend MediaLibrary.() -> T): T {
        val library = openMediaLibrary(resolve("library.db"))
        return try { library.block() } finally { library.close() }
    }

    @Test
    fun reportsMissingAndInvalidFilesAcrossRolesAndTrashWithoutChangingTheLibrary() = withFolder { folder ->
        val originals = folder.resolve("library.db.originals")
        val expected = folder.useLibrary {
            val film = MediaRef(MediaKind.MOVIE, movies.addMovie("Shore", 2020, null, null))
            val game = MediaRef(MediaKind.GAME, games.saveGame(null, GameDraft("Island")))
            val show = MediaRef(MediaKind.SERIES, series.addSeries(SeriesDraft("Stars")))
            val song = MediaRef(MediaKind.MUSIC, music.addSong(SongDraft("Cloud", "Dawn")))
            val known = mutableSetOf<Path>()
            suspend fun add(ref: MediaRef, role: ArtworkRole): Path {
                enrichment.setArtwork(ref, inspectArtwork(bytes), role)
                return Files.list(originals).use { paths -> paths.filter { it !in known }.findFirst().get() }.also { known.add(it) }
            }
            val missing = add(film, ArtworkRole.COVER)
            val zero = add(game, ArtworkRole.SCREENSHOT)
            val huge = add(show, ArtworkRole.BACKDROP)
            val directory = add(song, ArtworkRole.ARTIST)
            val short = add(film, ArtworkRole.LOGO)
            add(game, ArtworkRole.COVER)
            management.trash(setOf(show))
            assertTrue(enrichment.artworkUsage().unavailable.isEmpty())
            Files.delete(missing)
            Files.write(zero, byteArrayOf())
            RandomAccessFile(huge.toFile(), "rw").use { it.setLength(MAX_ARTWORK_BYTES + 1L) }
            Files.delete(directory)
            Files.createDirectory(directory)
            Files.write(short, bytes.copyOf(bytes.size - 1))
            setOf(
                UnavailableOriginal(film, "Shore", ArtworkRole.COVER, false),
                UnavailableOriginal(film, "Shore", ArtworkRole.LOGO, false),
                UnavailableOriginal(game, "Island", ArtworkRole.SCREENSHOT, false),
                UnavailableOriginal(show, "Stars", ArtworkRole.BACKDROP, true),
                UnavailableOriginal(song, "Cloud", ArtworkRole.ARTIST, false),
            )
        }
        folder.useLibrary {
            assertEquals(expected, enrichment.artworkUsage().unavailable.toSet())
            enrichment.clearCache()
            assertEquals(expected, enrichment.artworkUsage(verifyOriginals = true).unavailable.toSet())
            assertEquals(5L, Files.list(originals).use { it.count() })
        }
    }

    @Test
    fun onlyExplicitVerificationReadsSameSizeDamageAndLegacyRowsNeedNoDigest() = withFolder { folder ->
        val movie = folder.useLibrary {
            val ref = MediaRef(MediaKind.MOVIE, movies.addMovie("Sea", null, null, null))
            enrichment.setArtwork(ref, inspectArtwork(bytes))
            val file = Files.list(folder.resolve("library.db.originals")).use { it.findFirst().get() }
            Files.write(file, ByteArray(bytes.size))
            assertTrue(enrichment.artworkUsage().unavailable.isEmpty())
            assertEquals(ref, enrichment.artworkUsage(verifyOriginals = true).unavailable.single().ref)
            Files.write(file, bytes)
            assertTrue(enrichment.artworkUsage(verifyOriginals = true).unavailable.isEmpty())
            ref
        }
        DriverManager.getConnection("jdbc:sqlite:" + folder.resolve("library.db")).use { db ->
            db.createStatement().use { it.execute("DELETE FROM original_integrity") }
        }
        folder.useLibrary {
            assertTrue(enrichment.artworkUsage(verifyOriginals = true).unavailable.isEmpty())
            assertContentEquals(bytes, enrichment.artwork(movie).first()?.bytes)
        }
    }

    // Some Windows runners disallow creating symlinks without Developer Mode.
    private fun Path.linkTo(target: Path): Boolean = try {
        Files.createSymbolicLink(this, target)
        true
    } catch (_: UnsupportedOperationException) {
        false
    } catch (failure: IOException) {
        if (System.getProperty("os.name").startsWith("Windows")) false else throw failure
    }

    @Test
    fun neverReadsAFileLinkOrTreatsALinkedOriginalDirectoryAsAnImport() = withFolder { folder ->
        folder.useLibrary {
            val ref = MediaRef(MediaKind.MOVIE, movies.addMovie("Film", null, null, null))
            enrichment.setArtwork(ref, inspectArtwork(bytes))
            val root = folder.resolve("library.db.originals")
            val file = Files.list(root).use { it.findFirst().get() }
            val external = Files.move(file, folder.resolve("external"))
            if (!file.linkTo(external)) return@useLibrary
            assertEquals(ref, enrichment.artworkUsage().unavailable.single().ref)
            assertNull(enrichment.artwork(ref).first()?.bytes)
            Files.delete(file)
            Files.delete(root)
            val outside = Files.createDirectory(folder.resolve("outside"))
            val linkedOriginal = Files.move(external, outside.resolve(file.fileName))
            if (!root.linkTo(outside)) return@useLibrary
            assertEquals(ref, enrichment.artworkUsage().unavailable.single().ref)
            assertNull(enrichment.artwork(ref).first()?.bytes)
            assertFailsWith<IOException> { enrichment.setArtwork(ref, inspectArtwork(bytes)) }
            enrichment.removeArtwork(ref)
            assertContentEquals(bytes, Files.readAllBytes(linkedOriginal))
            assertEquals(1L, Files.list(outside).use { it.count() })
        }
    }

    @Test
    fun linkedCacheFilesDirectoriesAndCacheRootNeverOverwriteOrDeleteOriginals() = withFolder { folder ->
        val originals = folder.resolve("originals")
        val cache = folder.resolve("cache")
        val files = ArtworkFiles(originals.toString(), cache.toString())
        val key = files.save(true, bytes)
        val thumbs = Files.createDirectories(cache.resolve("thumbs-480-v1"))
        val original = originals.resolve(key)
        val preview = thumbs.resolve(key)
        if (!preview.linkTo(original)) return@withFolder
        assertNull(files.read(true, key, preview = true))
        assertFailsWith<IOException> { files.saveThumbnail(key, byteArrayOf(1)) }
        files.discardThumbnail(key)
        assertTrue(Files.isSymbolicLink(preview))
        assertFailsWith<IOException> { files.clearCache() }
        Files.delete(preview)
        Files.delete(thumbs)
        if (!thumbs.linkTo(originals)) return@withFolder
        assertNull(files.read(true, key, preview = true))
        assertFailsWith<IOException> { files.saveThumbnail(key, byteArrayOf(2)) }
        files.discardThumbnail(key)
        assertFailsWith<IOException> { files.clearCache() }
        Files.delete(thumbs)
        Files.delete(cache)
        val outside = Files.createDirectory(folder.resolve("external"))
        val linkedFile = Files.write(Files.createDirectory(outside.resolve("downloads")).resolve(key), bytes)
        if (!cache.linkTo(outside)) return@withFolder
        assertNull(files.read(false, key))
        files.remove(false, key)
        assertFailsWith<IOException> { files.clearCache() }
        assertContentEquals(bytes, Files.readAllBytes(linkedFile))
        Files.delete(cache)
        if (!originals.resolve("saved-images").linkTo(originals)) return@withFolder
        assertNull(files.read(false, key))
        assertFalse(files.hasDownload(key))
        assertFailsWith<IOException> { files.save(false, bytes) }
        files.remove(false, key)
        assertFailsWith<IOException> { files.clearCache() }
        assertContentEquals(bytes, Files.readAllBytes(original))
    }
}
