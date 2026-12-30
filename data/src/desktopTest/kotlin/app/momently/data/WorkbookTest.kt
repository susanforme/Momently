package app.momently.data

import app.momently.media.*
import java.nio.file.Files
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.w3c.dom.Element

class WorkbookTest {
    private fun parts(bytes: ByteArray): Map<String, String> =
        ZipInputStream(bytes.inputStream()).use { zip ->
            buildMap {
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val text = zip.readBytes().decodeToString(throwOnInvalidSequence = true)
                    assertNull(put(entry.name, text))
                    val root = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                        .parse(text.byteInputStream()).documentElement
                    assertEquals(0, root.getElementsByTagName("f").length)
                    assertEquals(0, root.getElementsByTagName("hyperlink").length)
                }
            }
        }

    private fun String.cells(): Map<String, Element> {
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(byteInputStream()).getElementsByTagName("c")
        return (0 until nodes.length).map { nodes.item(it) as Element }.associateBy { it.getAttribute("r") }
    }

    @Test
    fun includesTypedRowsAndFiltersRemovedAndPrivateFields() = runBlocking {
        val folder = Files.createTempDirectory("momently-workbook")
        val library = openMediaLibrary(folder.resolve("journal.db"))
        try {
            with(library) {
                val blank = parts(backup.exportXlsx())
                assertEquals(9, blank.size)
                for (id in 1..4) {
                    val sheet = blank.getValue("xl/worksheets/sheet$id.xml")
                    assertEquals("title", sheet.cells().getValue("A1").textContent)
                    assertFalse(sheet.cells().containsKey("A2"))
                }
                val day = LocalDate(2024, 2, 29)
                val film = movies.addMovie("海 & <岸> 🌊", 2002, 17, WatchDraft(day, "private note"))
                val ref = MediaRef(MediaKind.MOVIE, film)
                management.addTag(setOf(ref), "周末")
                management.addTag(setOf(ref), "token=secret")
                management.addTag(setOf(ref), "/private/file")
                movies.setFavorite(film, true)
                val game = games.saveGame(null, GameDraft("=SUM(1,2)", "PC", "Gold", priorMinutes = 30))
                games.logSession(game, day, 10)
                management.trashEvent(MediaRef(MediaKind.GAME, game), games.games.first().single().sessions.first().id)
                val show = series.addSeries(SeriesDraft("Show", note = "private note"))
                series.saveProgress(show, 1, 1, 5)
                val song = music.addSong(SongDraft("A / B", "AC/DC", "album=/private/music", rating = 0))
                music.logListen(song, day, "private note")
                val removed = movies.addMovie("removed", 1999, null, null)
                management.trash(setOf(MediaRef(MediaKind.MOVIE, removed)))
                val workbook = backup.exportXlsx()
                assertContentEquals(workbook, backup.exportXlsx())
                val xml = parts(workbook)
                val all = xml.values.joinToString()
                for (secret in listOf("private", "removed", "token=", "secret", film, game, song, show)) {
                    assertFalse(all.contains(secret))
                }
                fun sheet(id: Int) = xml.getValue("xl/worksheets/sheet$id.xml").cells()
                val games = sheet(1)
                assertEquals("inlineStr", games.getValue("A2").getAttribute("t"))
                assertEquals("=SUM(1,2)", games.getValue("A2").textContent)
                assertEquals("30", games.getValue("D2").textContent)
                assertEquals("0", games.getValue("H2").textContent)
                val movies = sheet(2)
                assertEquals("海 & <岸> 🌊", movies.getValue("A2").textContent)
                assertEquals("WATCHED", movies.getValue("C2").textContent)
                assertEquals("n", movies.getValue("D2").getAttribute("t"))
                assertEquals("8.5", movies.getValue("D2").textContent)
                assertEquals("b", movies.getValue("E2").getAttribute("t"))
                assertEquals("1", movies.getValue("E2").textContent)
                assertEquals(day.toString(), movies.getValue("G2").textContent)
                assertEquals("周末", movies.getValue("H2").textContent)
                assertEquals("STARTED", sheet(3).getValue("B2").textContent)
                val songs = sheet(4)
                assertEquals("AC/DC", songs.getValue("B2").textContent)
                assertEquals("LISTENED", songs.getValue("D2").textContent)
                assertEquals(0.0, songs.getValue("E2").textContent.toDouble())
            }
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun protectsSpreadsheetEscapesAndRejectsOversizedCellsAndArchives() = runBlocking {
        val backup = object : LibraryBackup {
            var value = "  @SUM\n_x0041_\u0001"
            var count = 1
            override suspend fun exportEntries() = List(count) {
                ManagedEntry(MediaRef(MediaKind.MOVIE, "id"), value, false, emptySet())
            }
            override suspend fun exportCsv(): String = error("Unexpected CSV request")
            override suspend fun exportJson(includeArtwork: Boolean): String = error("Unexpected JSON request")
            override suspend fun preview(json: String): BackupSummary = error("Unexpected preview")
            override suspend fun restore(json: String): BackupSummary = error("Unexpected restore")
        }
        val movie = parts(backup.exportXlsx()).getValue("xl/worksheets/sheet2.xml")
        assertEquals("  @SUM\n_x005F_x0041_\ufffd", movie.cells().getValue("A2").textContent)
        backup.value = "a".repeat(32_768)
        assertFailsWith<IllegalArgumentException> { backup.exportXlsx() }
        backup.value = "&".repeat(32_767)
        backup.count = 110
        assertFailsWith<IllegalArgumentException> { backup.exportXlsx() }
        Unit
    }
}
