package app.momently.data

import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

class CsvExportTest {
    @Test
    fun protectsQuotedAndObscuredFormulaPrefixesWithoutBreakingMultilineCells() {
        for (value in listOf("=1+1", "+SUM(A1)", "-1+2", "@SUM", "\tcmd", "\ncmd", " ＝A1", "\uFEFF +2", "\u200B-1")) {
            assertEquals("\"'$value\"", csvCell(value))
        }
        assertEquals("\"中文 🌊,\"\"Oceans\"\"\r\nnext\"", csvCell("中文 🌊,\"Oceans\"\r\nnext"))
        assertEquals("\"a,\"\"=1+1\"", csvCell("a,\"=1+1"))
    }

    @Test
    fun exportsVisibleSummariesOnlyAndExcludesLocationsCredentialsAndNotes() = runBlocking {
        val folder = Files.createTempDirectory("momently-csv")
        val library = openMediaLibrary(folder.resolve("journal.db"))
        try {
            with(library) {
                val empty = backup.exportCsv()
                assertTrue(empty.startsWith("\uFEFF\"type\",\"title\""))
                assertTrue(empty.endsWith("\r\n"))
                val day = LocalDate(2024, 2, 29)
                val movie = movies.addMovie("海, \"岸\" 🌊", 2002, 17, WatchDraft(day, "private note"))
                val ref = MediaRef(MediaKind.MOVIE, movie)
                management.addTag(setOf(ref), "周末")
                management.addTag(setOf(ref), "token=hidden")
                management.addTag(setOf(ref), "path=/Users/Ada/private")
                management.addTag(setOf(ref), "file:/private/file")
                management.addTag(setOf(ref), "/private.mkv")
                management.addTag(setOf(ref), "【../private】")
                management.addTag(setOf(ref), "Authorization: Basic hidden")
                movies.setFavorite(movie, true)
                val game = games.saveGame(null, GameDraft("=SUM(1,2)", "PC", "Gold", priorMinutes = 30, notes = "private note"))
                games.logSession(game, day, 10)
                games.logSession(game, day, 20)
                val hidden = games.games.first().single().sessions.first()
                management.trashEvent(MediaRef(MediaKind.GAME, game), hidden.id)
                val show = series.addSeries(SeriesDraft("Series [C:\\Users\\Ada\\private]", note = "private note"))
                series.recordEpisode(show, 1, 2, WatchDraft(day))
                val song = music.addSong(SongDraft("A / B", "AC/DC", "Album=/Users/Ada/private/music", rating = 0))
                music.logListen(song, day, "private note")
                val removed = movies.addMovie("removed", 1999, null, null)
                management.trash(setOf(MediaRef(MediaKind.MOVIE, removed)))
                servers.save(ServerProfile("private-account", ServerKind.EMBY, "Home",
                    "https://private.example", "server", "private-user", "private-name"))

                val csv = backup.exportCsv()
                assertTrue(csv.startsWith(empty))
                assertContentEquals(byteArrayOf(0xef.toByte(), 0xbb.toByte(), 0xbf.toByte()), csv.encodeToByteArray().copyOf(3))
                assertEquals(4, csv.removePrefix(empty).split("\r\n").count { it.isNotEmpty() })
                assertTrue(csv.contains("\"MOVIE\",\"海, \"\"岸\"\" 🌊\",\"2002\""))
                assertTrue(csv.contains("\"WATCHED\",\"8.5\",\"true\",\"\",\"1\",\"2024-02-29\",\"[\"\"周末\"\"]\""))
                assertTrue(csv.contains("\"GAME\",\"'=SUM(1,2)\",\"\",\"PC\",\"Gold\""))
                assertTrue(csv.contains("\"BACKLOG\",\"\",\"false\",\"40\",\"1\",\"2024-02-29\""))
                assertTrue(csv.contains("\"MUSIC\",\"A / B\",\"\",\"\",\"\",\"AC/DC\",\"\",\"LISTENED\",\"0\""))
                assertTrue(csv.contains("\"SERIES\",\"\",\"\",\"\",\"\",\"\",\"\",\"STARTED\""))
                for (secret in listOf("private", "removed", "/Users", "token=", "hidden", movie, game, show, song)) {
                    assertFalse(csv.contains(secret))
                }
            }
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }
}
