package app.momently.data

import app.momently.data.servers.ManagedServers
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

class ServerPosterStorageTest {
    private val home = ServerProfile("home", ServerKind.JELLYFIN, "Home", "https://example.org", "private", "user", "Ada")
    private val other = home.copy(id = "office", kind = ServerKind.EMBY, baseUrl = "https://example.net")
    private val movie = RemoteItem("home", MediaKind.MOVIE, "Local film")

    private fun image(width: Int): Artwork {
        val bytes = ByteArrayOutputStream()
        ImageIO.write(BufferedImage(width, 18, BufferedImage.TYPE_INT_RGB), "png", bytes)
        return inspectArtwork(bytes.toByteArray())
    }

    private fun ServerBinding.poster() = image(12).copy(
        source = ArtworkSource.SERVER, linkedId = "$profileId:$remoteId",
    )

    private fun withDatabase(block: suspend (Path) -> Unit) = runBlocking {
        val folder = Files.createTempDirectory("momently-server-art")
        try {
            block(folder.resolve("library.db"))
        } finally {
            folder.toFile().deleteRecursively()
        }
    }

    private suspend fun <T> Path.useLibrary(block: suspend MediaLibrary.() -> T): T {
        val library = openMediaLibrary(this)
        return try { library.block() } finally { library.close() }
    }

    private suspend fun MediaLibrary.importFilm(profile: ServerProfile): ServerBinding {
        servers.save(profile)
        servers.apply(profile.id, "films", listOf(ImportChoice(movie, null)))
        return servers.bindings(profile.id).single()
    }

    private fun Path.cacheCount(): Long {
        val folders = listOf(resolveSibling("$fileName.cache"), resolveSibling("$fileName.originals/saved-images"))
        return folders.filter { Files.exists(it) }.sumOf { directory ->
            Files.walk(directory).use { stream -> stream.filter { Files.isRegularFile(it) }.count() }
        }
    }

    @Test
    fun failedThumbnailIndexWriteLeavesNoPrivatePreview() = withDatabase { path ->
        val film = path.useLibrary {
            val row = importFilm(home)
            enrichment.setArtwork(row.ref, row.poster())
            row
        }
        DriverManager.getConnection("jdbc:sqlite:$path").use { db ->
            db.createStatement().use {
                it.execute("CREATE TRIGGER fail_preview BEFORE INSERT ON thumbnail_cache BEGIN SELECT RAISE(ABORT, 'test'); END")
            }
        }
        path.useLibrary {
            assertFailsWith<java.sql.SQLException> {
                enrichment.thumbnail(film.ref) { image(6).bytes!! }.first()
            }
            assertEquals(1L, path.cacheCount())
            servers.clearPosters(home.id)
            assertEquals(0L, path.cacheCount())
        }
    }

    @Test
    fun reindexesExistingThumbnailWithoutRenderingOrTouchingTheOriginal() = withDatabase { path ->
        val preview = image(6).bytes!!
        val film = path.useLibrary {
            val row = importFilm(home)
            enrichment.setArtwork(row.ref, row.poster())
            enrichment.thumbnail(row.ref) { preview }.first()
            row
        }
        DriverManager.getConnection("jdbc:sqlite:$path").use { db ->
            db.createStatement().use { it.execute("DELETE FROM thumbnail_cache") }
        }
        path.useLibrary {
            assertTrue(enrichment.artworkUsage().cleanupPending)
            assertContentEquals(preview, enrichment.thumbnail(film.ref) { error("Unexpected render") }.first()?.bytes)
            assertFalse(enrichment.artworkUsage().cleanupPending)
            assertContentEquals(film.poster().bytes, enrichment.artwork(film.ref).first()?.bytes)
        }
    }

    @Test
    fun failedDiskCleanupCannotBlockSignOutAndCanBeRetried() = withDatabase { path ->
        path.useLibrary {
            val row = importFilm(home)
            enrichment.setArtwork(row.ref, row.poster())
            enrichment.thumbnail(row.ref) { image(6).bytes!! }.first()
            val downloads = path.resolveSibling("library.db.originals/saved-images")
            val key = Files.list(downloads).use { it.findFirst().get() }
            // A non-empty directory cannot be deleted, even by a privileged test runner.
            Files.delete(key)
            Files.createDirectory(key)
            val remaining = Files.write(key.resolve("blocked"), byteArrayOf(1))
            val manager = ManagedServers(servers, { error("Offline sign-out cannot require network access") })
            try {
                manager.signOut(home)
            } finally {
                manager.close()
            }
            assertNull(enrichment.artwork(row.ref).first())
            assertTrue(enrichment.artworkUsage().cleanupPending)
            assertEquals(0L, enrichment.artworkUsage().thumbnails)
            assertFailsWith<java.io.IOException> { enrichment.clearCache() }
            Files.delete(remaining)
            enrichment.clearCache()
            assertEquals(ArtworkUsage(0, 0, 0), enrichment.artworkUsage())
            // Unreadable folders must not masquerade as empty directories.
            Files.delete(downloads)
            Files.write(downloads, byteArrayOf(1))
            assertFailsWith<java.io.IOException> { enrichment.artworkUsage() }
            assertFailsWith<java.io.IOException> { enrichment.clearCache() }
        }
    }

    @Test
    fun offlineSignOutClearsOnlyItsOwnPostersAndThumbnails() = withDatabase { path ->
        val (first, second) = path.useLibrary {
            val first = importFilm(home)
            val second = importFilm(other)
            for (binding in listOf(first, second)) {
                enrichment.setArtwork(binding.ref, binding.poster())
                assertContentEquals(image(6).bytes, enrichment.thumbnail(binding.ref) { image(6).bytes!! }.first()?.bytes)
            }
            enrichment.setArtwork(first.ref, image(20), ArtworkRole.BACKDROP)
            assertEquals(4L, path.cacheCount())
            first to second
        }
        path.useLibrary {
            val manager = ManagedServers(servers, { error("Offline sign-out cannot require network access") })
            try {
                manager.signOut(home)
            } finally {
                manager.close()
            }
            assertNull(enrichment.artwork(first.ref).first())
            assertContentEquals(image(20).bytes, enrichment.artwork(first.ref, ArtworkRole.BACKDROP).first()?.bytes)
            assertContentEquals(second.poster().bytes, enrichment.artwork(second.ref).first()?.bytes)
            assertEquals(listOf(first), servers.bindings(home.id))
            assertEquals(2L, path.cacheCount())
            servers.remove(other.id)
            assertNull(enrichment.artwork(second.ref).first())
            assertEquals(0L, path.cacheCount())
            assertEquals(2, movies.entries.first().size)
        }
    }

    @Test
    fun unlinkIsAtomicAndDoesNotDeleteAnUnrelatedRoleOrPersonalReplacement() = withDatabase { path ->
        path.useLibrary {
            val film = importFilm(home)
            val show = movie.copy(kind = MediaKind.SERIES, title = "Show")
            servers.apply(home.id, "shows", listOf(ImportChoice(show, null)))
            val series = servers.bindings(home.id).single { it.ref.kind == MediaKind.SERIES }
            enrichment.setArtwork(film.ref, film.poster())
            enrichment.setArtwork(series.ref, series.poster())
            enrichment.setArtwork(film.ref, image(7), ArtworkRole.LOGO)
            assertFailsWith<ServerFailure> { servers.unlink(film.copy(title = "Outdated")) }
            assertEquals(2L, path.cacheCount())
            assertContentEquals(film.poster().bytes, enrichment.artwork(film.ref).first()?.bytes)
            servers.unlink(film)
            assertNull(enrichment.artwork(film.ref).first())
            assertContentEquals(image(7).bytes, enrichment.artwork(film.ref, ArtworkRole.LOGO).first()?.bytes)
            assertEquals(1L, path.cacheCount())
            assertContentEquals(series.poster().bytes, enrichment.artwork(series.ref).first()?.bytes)
            enrichment.setArtwork(series.ref, image(9))
            servers.unlink(series)
            assertContentEquals(image(9).bytes, enrichment.artwork(series.ref).first()?.bytes)
            assertEquals(0L, path.cacheCount())
        }
    }

    @Test
    fun portableBackupOmitsAuthenticatedImagesAndPreservesIndependentLocalRoles() = withDatabase { path ->
        val (ref, archive) = path.useLibrary {
            val film = importFilm(home)
            enrichment.setArtwork(film.ref, film.poster())
            enrichment.setArtwork(film.ref, image(20), ArtworkRole.BACKDROP)
            enrichment.setArtwork(film.ref, image(8), ArtworkRole.LOGO)
            val archive = backup.exportJson(includeArtwork = true)
            assertFalse(archive.contains("SERVER"))
            assertFalse(archive.contains(home.baseUrl))
            assertFalse(archive.contains(film.poster().linkedId!!))
            assertEquals(2, backup.preview(archive).originals)
            enrichment.clearCache()
            assertNull(enrichment.artwork(film.ref).first()?.bytes)
            assertEquals(0L, path.cacheCount())
            assertContentEquals(image(8).bytes, enrichment.artwork(film.ref, ArtworkRole.LOGO).first()?.bytes)
            film.ref to archive
        }
        path.resolveSibling("restored.db").useLibrary {
            backup.restore(archive)
            assertNull(enrichment.artwork(ref).first())
            assertContentEquals(image(20).bytes, enrichment.artwork(ref, ArtworkRole.BACKDROP).first()?.bytes)
            assertContentEquals(image(8).bytes, enrichment.artwork(ref, ArtworkRole.LOGO).first()?.bytes)
            enrichment.removeArtwork(ref, ArtworkRole.BACKDROP)
            assertContentEquals(image(8).bytes, enrichment.artwork(ref, ArtworkRole.LOGO).first()?.bytes)
            assertNull(enrichment.artwork(ref, ArtworkRole.BACKDROP).first())
        }
    }

    @Test
    fun invalidOrStaleBindingCannotReplaceArtworkOrLeavePrivateDownloadsBehind() = withDatabase { path ->
        path.useLibrary {
            val binding = importFilm(home)
            val target = importFilm(other)
            val saved = image(11)
            enrichment.setArtwork(binding.ref, saved)
            val poster = binding.poster()
            for (invalid in listOf(null, "", "home", ":home", "home:", "home:home:other", "home:missing", "office:home")) {
                assertFailsWith<IllegalArgumentException> {
                    enrichment.setArtwork(binding.ref, poster.copy(linkedId = invalid))
                }
            }
            assertFailsWith<IllegalArgumentException> { enrichment.setArtwork(target.ref, poster) }
            assertFailsWith<IllegalArgumentException> { enrichment.setArtwork(binding.ref, poster, ArtworkRole.BACKDROP) }
            assertFailsWith<IllegalArgumentException> {
                enrichment.setArtwork(binding.ref, poster.copy(url = "https://example.org/poster"))
            }
            management.trash(setOf(binding.ref))
            assertFailsWith<IllegalArgumentException> { enrichment.setArtwork(binding.ref, poster) }
            management.restore(setOf(binding.ref))
            servers.unlink(binding)
            assertFailsWith<IllegalArgumentException> { enrichment.setArtwork(binding.ref, poster) }
            assertContentEquals(saved.bytes, enrichment.artwork(binding.ref).first()?.bytes)
            assertEquals(0L, path.cacheCount())
        }
    }
}
