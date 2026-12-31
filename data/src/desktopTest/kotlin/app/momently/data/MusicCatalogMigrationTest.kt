package app.momently.data

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.momently.db.MomentlyDatabase
import app.momently.media.*
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import java.util.Properties
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

class MusicCatalogMigrationTest {
    private fun database(test: suspend (Path) -> Unit) = runBlocking {
        val root = Files.createTempDirectory("momently-catalog-upgrade")
        val path = root.resolve("old.db")
        try {
            test(path)
            DriverManager.getConnection("jdbc:sqlite:$path").use { connection ->
                connection.createStatement().use { sql ->
                    sql.executeQuery("PRAGMA foreign_key_check").use { assertFalse(it.next()) }
                    sql.executeQuery("PRAGMA integrity_check").use {
                        assertTrue(it.next())
                        assertEquals("ok", it.getString(1))
                    }
                }
            }
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun removesNameConstraintsWithoutLosingSongsReferencesOrHistory() = database { path ->
        val driver = JdbcSqliteDriver(
            url = "jdbc:sqlite:$path",
            properties = Properties().apply { setProperty("foreign_keys", "true") },
        )
        try {
            fun sql(text: String) { driver.execute(null, text, 0) }
            val schema = checkNotNull(javaClass.getResource("/library-v1.sql")).readText()
            schema.split(';').filter { it.isNotBlank() }.forEach(::sql)
            MomentlyDatabase.Schema.migrate(driver, 1L, 31L)
            sql("PRAGMA user_version = 31")
            sql("INSERT INTO music_artist VALUES ('a', 'Echo'), ('b', 'Guest')")
            sql("INSERT INTO music_album VALUES ('record', 'a', 'Rain'), ('live', 'b', 'Act')")
            sql("INSERT INTO music_song VALUES (41, 'song', 'a', 'Waves')")
            sql("INSERT INTO music_record VALUES ('song', 12, 1, 'Song review')")
            sql("INSERT INTO music_credit VALUES ('song', 'b', 1)")
            sql("INSERT INTO music_release VALUES ('song', 'live', 2, 2)")
            sql("INSERT INTO music_track VALUES ('song', 'record', 1)")
            sql("INSERT INTO music_listen VALUES (93, 'event', 'song', '2020-09-30', 'Note', NULL)")
            sql("INSERT INTO music_details VALUES ('song', 'Test', 1)")
            assertFails { sql("INSERT INTO music_artist VALUES ('other', 'Echo')") }
            assertFails { sql("INSERT INTO music_album VALUES ('other', 'a', 'Rain')") }
        } finally {
            driver.close()
        }
        val current = openMediaLibrary(path)
        try {
            assertTrue(current.movies.entries.first().isEmpty())
            assertTrue(current.games.games.first().isEmpty())
            with(current.music) {
                val song = songs.first().single()
                assertEquals("song", song.id)
                assertEquals("a", song.artistId)
                assertEquals("record", song.albumId)
                assertEquals(listOf("b"), song.collaboratorIds)
                assertEquals("live", song.releases.single().albumId)
                assertEquals("event", song.listens.single().id)
                assertEquals("Song review", song.details.note)
                assertEquals("Test", song.details.genre)
                assertNotEquals("a", saveArtist(null, ArtistDraft("Echo")))
                assertNotEquals("record", saveAlbum(null, AlbumDraft("Rain", "a", "Deluxe")))
                assertEquals(song, songs.first().single())
            }
        } finally {
            current.close()
        }
    }

    @Test
    fun retainsCatalogCreatedBeforeTheVersionBump() = database { path ->
        val previous = openMediaLibrary(path)
        val artists: List<MusicArtist>
        val albums: List<MusicAlbum>
        val steam = StoreGame(GameStore.STEAM, "76561198000000001", "42", "River", 720)
        val edition: String
        val game: Game
        try {
            val movie = previous.movies.addMovie("River", 2004, 15, null)
            edition = previous.movies.saveEdition(movie, null, EditionDraft("Cinema", 90))
            previous.movies.addEditionWatch(movie, edition, WatchDraft(LocalDate(2024, 1, 12), "First"))
            previous.games.confirmStoreGames(previous.games.previewStoreGames(listOf(steam)))
            game = previous.games.games.first().single()
            val music = previous.music
            val recording = music.addSong(SongDraft("Water", "Echo", "Rain"))
            val song = music.songs.first().single()
            music.saveArtist(song.artistId, ArtistDraft("Echo", listOf("回声"), "Bio", recording, "Q18"))
            music.saveArtist(null, ArtistDraft("Echo"))
            val album = music.saveAlbum(null, AlbumDraft("Rain", song.artistId, "LP", 17, true, "Review"))
            val listen = music.saveAlbumListen(album, null, LocalDate(2024, 4, 2), "Listen")
            music.setAlbumListenTrashed(listen, true)
            artists = music.artists.first()
            albums = music.albums.first()
        } finally {
            previous.close()
        }
        DriverManager.getConnection("jdbc:sqlite:$path").use { db ->
            db.createStatement().use { sql ->
                // The fixture predates platform details and session start times.
                sql.execute("DROP TABLE steam_game_title")
                sql.execute("ALTER TABLE game_entry DROP COLUMN custom_title")
                sql.execute("ALTER TABLE game_entry DROP COLUMN ownership")
                sql.execute("ALTER TABLE game_entry DROP COLUMN device")
                sql.execute("ALTER TABLE game_session DROP COLUMN started_at")
                sql.execute("PRAGMA user_version = 31")
            }
        }
        val current = openMediaLibrary(path)
        try {
            assertEquals(artists, current.music.artists.first())
            assertEquals(albums, current.music.albums.first())
            val movie = current.movies.entries.first().single()
            assertEquals(edition, movie.editions.single().id)
            assertEquals(edition, movie.watches.single().editionId)
            assertEquals(game, current.games.games.first().single())
            assertEquals(720L, game.totalMinutes)
            assertEquals("42", current.screenshots.games.first().single().steamAppId)
        } finally {
            current.close()
        }
    }
}
