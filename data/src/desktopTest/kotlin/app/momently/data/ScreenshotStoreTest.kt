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
import kotlinx.datetime.LocalDate

class ScreenshotStoreTest {
    private fun image(color: Int = 12) = ByteArrayOutputStream().apply {
        val bitmap = BufferedImage(35, 20, BufferedImage.TYPE_INT_RGB)
        bitmap.setRGB(0, 0, color)
        ImageIO.write(bitmap, "png", this)
    }.toByteArray()

    private fun database(test: suspend MediaLibrary.(Path) -> Unit) = runBlocking {
        val dir = Files.createTempDirectory("momently-screenshots")
        val library = openMediaLibrary(dir.resolve("journal.db"))
        try {
            library.test(dir)
        } finally {
            library.close()
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun keepsDistinctAssociationsAndPathsAcrossRenameAndReopen() = database { root ->
        val first = games.saveGame(null, GameDraft("Town", "PC"), GamePage.Steam.resolve("123"))
        val second = games.saveGame(null, GameDraft("Sea"))
        assertEquals("123", screenshots.games.first().single { it.id == first }.steamAppId)
        games.logSession(first, LocalDate(2024, 2, 17), 40)
        val session = games.games.first().single { it.id == first }.sessions.single().id
        val draft = ScreenshotDraft(
            first, "Private.jpg", "PC", "Standard", session, "2024-02-17T20:44:00", "Secret note", "STEAM",
        )
        val before = backup.exportJson()
        val withArt = backup.exportJson(true)
        val original = image()
        val a = screenshots.add(draft, original)
        val b = screenshots.add(ScreenshotDraft(first, "notes.png"), image(34))
        val c = screenshots.add(ScreenshotDraft(second, "third.png"), original)
        assertEquals(35, a.width)
        assertEquals(20, a.height)
        assertEquals(original.originalDigest(), a.sha256)
        assertTrue(a.relativePath.startsWith("screenshots/$first/2024/02/"))
        assertTrue(a.relativePath.endsWith(".png"))
        assertTrue(b.relativePath.startsWith("screenshots/$first/undated/"))
        assertEquals(a.relativePath, c.relativePath)
        assertEquals(original.size.toLong() + b.byteCount, enrichment.artworkUsage().originals)
        assertEquals(before, backup.exportJson())
        assertEquals(withArt, backup.exportJson(true))
        games.saveGame(first, GameDraft("New title"))
        val reopened = openMediaLibrary(root.resolve("journal.db"))
        try {
            assertEquals(listOf(a, b), reopened.screenshots.list(first).first())
            assertEquals(listOf(c), reopened.screenshots.list(second).first())
            assertContentEquals(original, reopened.screenshots.read(a.id))
        } finally {
            reopened.close()
        }
    }

    @Test
    fun preventsStaleBatchEditsAndOnlyReleasesTheLastPurgedReference() = database { root ->
        val a = games.saveGame(null, GameDraft("A"))
        val b = games.saveGame(null, GameDraft("B"))
        games.logSession(b, LocalDate(2024, 4, 3), 10)
        val session = games.games.first().single { it.id == b }.sessions.single().id
        val draft = ScreenshotDraft(a, "first.png")
        assertFailsWith<IllegalStateException> { screenshots.add(draft.copy(sessionId = session), image()) }
        val one = screenshots.add(draft, image())
        val two = screenshots.add(draft.copy(fileName = "second.png"), image())
        val path = root.resolve("journal.db.originals").resolve(one.relativePath)
        val ids = setOf(one.id, two.id)
        assertFailsWith<IllegalStateException> { screenshots.reassign(ids + "gone", b) }
        assertEquals(2, screenshots.list(a).first().size)
        screenshots.reassign(ids, b, "PC", "A", session)
        screenshots.describe(one.id, "Edited")
        assertTrue(screenshots.list(b).first().all { it.draft.sessionId == session })
        assertFailsWith<IllegalStateException> { screenshots.purge(ids) }
        screenshots.remove(ids)
        assertNull(screenshots.read(one.id))
        assertTrue(screenshots.list().first().isEmpty())
        assertEquals(2, screenshots.removed().first().size)
        screenshots.undo(setOf(one.id))
        assertEquals("Edited", screenshots.list().first().single().draft.description)
        screenshots.purge(setOf(two.id))
        assertContentEquals(image(), screenshots.read(one.id))
        screenshots.remove(setOf(one.id))
        assertTrue(Files.exists(path))
        screenshots.purge(setOf(one.id))
        assertFalse(Files.exists(path))
        assertTrue(screenshots.removed().first().isEmpty())
    }

    @Test
    fun rollsBackFilesAndRejectsSameLengthDamageAndPathEscapes() = database { root ->
        val id = games.saveGame(null, GameDraft("Test"))
        val draft = ScreenshotDraft(id, "first.png")
        val a = screenshots.add(draft, image())
        val folder = root.resolve("journal.db.originals")
        assertFails { screenshots.add(draft, image(99), id = a.id) }
        assertEquals(1L, Files.walk(folder).use { paths -> paths.filter { Files.isRegularFile(it) }.count() })
        assertEquals(listOf(a), screenshots.list().first())
        val path = folder.resolve(a.relativePath)
        Files.write(path, image().also { it[it.lastIndex] = 0 })
        assertNull(screenshots.read(a.id))
        assertFailsWith<IllegalStateException> { screenshots.add(draft, image()) }
        val outside = Files.write(root.resolve("other.png"), image())
        DriverManager.getConnection("jdbc:sqlite:" + root.resolve("journal.db")).use { db ->
            db.createStatement().use {
                it.execute("UPDATE screenshot_asset SET relative_path = '../other.png'")
            }
        }
        assertNull(screenshots.read(a.id))
        screenshots.remove(setOf(a.id))
        screenshots.purge(setOf(a.id))
        assertContentEquals(image(), Files.readAllBytes(outside))
    }

    @Test
    fun refusesSymlinksOnPublishReadAndPurge() = database { root ->
        val id = games.saveGame(null, GameDraft("Test"))
        val draft = ScreenshotDraft(id, "first.png")
        val folder = Files.createDirectories(root.resolve("journal.db.originals/screenshots"))
        val outside = Files.createDirectory(root.resolve("source"))
        val link = folder.resolve(id)
        try {
            Files.createSymbolicLink(link, outside)
        } catch (_: java.nio.file.FileSystemException) {
            // Windows requires a developer setting or a specific user privilege for symlink creation.
            org.junit.Assume.assumeTrue("Symbolic links unavailable", false)
        }
        assertFailsWith<java.io.IOException> { screenshots.add(draft, image()) }
        assertEquals(0L, Files.list(outside).use { it.count() })
        Files.delete(link)
        val a = screenshots.add(draft, image())
        val path = root.resolve("journal.db.originals").resolve(a.relativePath)
        val source = Files.move(path, outside.resolve("source.png"))
        Files.createSymbolicLink(path, source)
        assertNull(screenshots.read(a.id))
        screenshots.remove(setOf(a.id))
        screenshots.purge(setOf(a.id))
        assertContentEquals(image(), Files.readAllBytes(source))
    }

    @Test
    fun steamSuggestionsRequireOneDistinctAppAcrossLinksAndAccounts() = database { root ->
        val game = games.saveGame(null, GameDraft("Game"))
        DriverManager.getConnection("jdbc:sqlite:" + root.resolve("journal.db")).use { db ->
            db.createStatement().use { sql ->
                for (account in listOf("a", "b")) {
                    sql.execute("INSERT INTO game_holding VALUES ('$game', 'STEAM', '$account', '42', 'Game', 10, NULL, 1)")
                }
                assertEquals("42", screenshots.games.first().single().steamAppId)
                sql.execute("INSERT INTO game_holding VALUES ('$game', 'STEAM', 'a', '55', 'Game', 10, NULL, 2)")
                assertNull(screenshots.games.first().single().steamAppId)
            }
        }
    }

    @Test
    fun rebuildsIndependentThumbnailsAfterClearingTheCache() = database {
        val first = games.saveGame(null, GameDraft("Town"))
        val shot = screenshots.add(ScreenshotDraft(first, "test.png"), image())
        val preview = image(43)
        var renders = 0
        suspend fun render(art: Artwork): ByteArray {
            assertContentEquals(image(), art.bytes)
            renders++
            return preview
        }
        repeat(2) { assertContentEquals(preview, screenshots.thumbnail(shot.id, render = ::render)?.bytes) }
        assertEquals(1, renders)
        assertEquals(preview.size.toLong(), enrichment.artworkUsage().thumbnails)
        enrichment.clearCache()
        assertEquals(0L, enrichment.artworkUsage().thumbnails)
        assertContentEquals(image(), screenshots.read(shot.id))
        assertContentEquals(preview, screenshots.thumbnail(shot.id, render = ::render)?.bytes)
        assertEquals(2, renders)
    }
}
