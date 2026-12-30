package app.momently

import app.momently.media.Artwork
import app.momently.media.ArtworkSource
import app.momently.media.MediaKind
import app.momently.media.MediaRef
import app.momently.media.VaultSettings
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class DesktopDataTest {
    private fun isolated(block: suspend (Path) -> Unit) = runBlocking {
        val root = Files.createTempDirectory("momently-home-")
        try {
            block(root)
        } finally {
            Files.walk(root).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach(Files::delete) }
        }
    }

    @Test
    fun recordsArtworkAndDefaultVaultSurviveReopeningTheSameCustomHome() = isolated { root ->
        val home = root.resolve("Private library")
        val settings = VaultSettings(encrypted = false)
        val bytes = ByteArrayOutputStream().apply {
            ImageIO.write(BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB), "png", this)
        }.toByteArray()
        val library = openDesktopLibrary(home.toString())
        val ref: MediaRef
        val version: String
        try {
            ref = MediaRef(MediaKind.MOVIE, library.movies.addMovie("Test", null, null, null))
            library.enrichment.setArtwork(ref, Artwork(ArtworkSource.FILE, null, 1, 1, bytes))
            library.enrichment.thumbnail(ref) { bytes }.first()
            version = checkNotNull(library.backup.vault).backup(settings).id
        } finally {
            library.close()
        }
        assertTrue(Files.isRegularFile(home.resolve("momently.db")))
        for (suffix in listOf("originals", "cache", "vault")) {
            assertTrue(Files.isDirectory(home.resolve("momently.db.$suffix")))
        }
        val reopened = openDesktopLibrary(home.toString())
        try {
            assertEquals(ref.id, reopened.movies.entries.first().single().id)
            assertContentEquals(bytes, reopened.enrichment.artwork(ref).first()?.bytes)
            assertContentEquals(bytes, reopened.enrichment.thumbnail(ref) { error("Lost thumbnail") }.first()?.bytes)
            assertEquals(version, checkNotNull(reopened.backup.vault).history(settings).single().id)
        } finally {
            reopened.close()
        }
        val other = openDesktopLibrary(root.resolve("Other library").toString())
        try {
            assertTrue(other.movies.entries.first().isEmpty())
            assertTrue(checkNotNull(other.backup.vault).history(settings).isEmpty())
        } finally {
            other.close()
        }
    }

    @Test
    fun invalidLocationsAndCollisionsNeverBecomeAnAlternateDatabase() = isolated { root ->
        val marker = Files.writeString(root.resolve("file"), "unchanged")
        for (invalid in listOf("", "relative", root.root.toString(), root.resolve("../other").toString(),
            "//remote/share", "\\\\remote\\share", marker.toString())) {
            assertFails { privateDatabase(invalid) }
        }
        val home = root.resolve("Private")
        privateDatabase(home.toString())
        Files.writeString(home.resolve("momently.db.vault"), "not a directory")
        assertFails { privateDatabase(home.toString()) }
        assertFalse(Files.exists(home.resolve("momently.db")))
        assertEquals("unchanged", Files.readString(marker))
    }

    @Test
    fun posixKeepsTheHomePrivateAndRefusesRedirectedArtwork() = isolated { root ->
        if ("posix" !in root.fileSystem.supportedFileAttributeViews()) return@isolated
        assertFails { privateDatabase(root.resolve("split\\library").toString()) }
        val home = root.resolve("Private")
        privateDatabase(home.toString())
        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(home)))
        Files.setPosixFilePermissions(home, PosixFilePermissions.fromString("rwxr-xr-x"))
        assertFails { privateDatabase(home.toString()) }
        Files.setPosixFilePermissions(home, PosixFilePermissions.fromString("rwx------"))
        Files.createSymbolicLink(home.resolve("momently.db.originals"), root)
        assertFails { privateDatabase(home.toString()) }
    }
}
