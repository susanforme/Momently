package app.momently.data

import app.momently.media.MovieLibrary
import app.momently.media.WatchDraft
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import java.sql.SQLException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate

class DesktopLibraryTest {
    private suspend fun withDatabase(block: suspend (Path) -> Unit) {
        val dir = Files.createTempDirectory("momently-")
        try {
            block(dir.resolve("新建 资料库").resolve("library.db"))
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    private suspend fun Path.withLibrary(block: suspend (MovieLibrary) -> Unit) {
        val library = openMediaLibrary(this)
        try {
            block(library.movies)
        } finally {
            library.close()
        }
    }

    private fun Path.executeSql(sql: String) {
        DriverManager.getConnection("jdbc:sqlite:$this").use { connection ->
            connection.createStatement().use { it.execute(sql) }
        }
    }

    @Test
    fun survivesReopenAndDistinguishesUnknownDateFromWatchlist() = runTest {
        withDatabase { path ->
            path.withLibrary { library ->
                assertTrue(library.entries.first().isEmpty())
                library.addMovie(" 远岸 ", 2024, 0, WatchDraft(null, "First"))
                library.addMovie("秋灯", null, null, null)
            }
            assertTrue(Files.isRegularFile(path))
            path.withLibrary { library ->
                val movies = library.entries.first()
                assertEquals(listOf("秋灯", "远岸"), movies.map { it.title })
                assertTrue(movies.first().watches.isEmpty())
                assertNull(movies.first().rating)
                assertEquals(0, movies.last().rating)
                assertEquals(2024, movies.last().year)
                assertNull(movies.last().watches.single().date)
                assertEquals("First", movies.last().watches.single().note)
            }
        }
    }

    @Test
    fun statusOnlyMarkPersistsAndNeverReplacesRealViewings() = runTest {
        withDatabase { path ->
            path.withLibrary { library ->
                val id = library.addMovie("Remembered", null, 16, null)
                assertFalse(library.entries.first().single().watched)
                library.setSeenWithoutHistory(id, true)
                assertFailsWith<IllegalStateException> { library.setSeenWithoutHistory("missing", true) }
            }
            path.withLibrary { library ->
                val movie = library.entries.first().single()
                assertTrue(movie.watched)
                assertTrue(movie.seenWithoutHistory)
                assertTrue(movie.watches.isEmpty())
                library.setSeenWithoutHistory(movie.id, false)
                assertFalse(library.entries.first().single().watched)
                library.setSeenWithoutHistory(movie.id, true)
                library.addWatch(movie.id, WatchDraft(null, "Actual viewing"))
                library.setSeenWithoutHistory(movie.id, false)
                val updated = library.entries.first().single()
                assertTrue(updated.watched)
                assertFalse(updated.seenWithoutHistory)
                assertEquals("Actual viewing", updated.watches.single().note)
                assertEquals(16, updated.rating)
            }
        }
    }

    @Test
    fun rewatchAndCorrectionPreserveIdentityAndRating() = runTest {
        withDatabase { path ->
            path.withLibrary { library ->
                val date = LocalDate(2026, 6, 1)
                val id = library.addMovie("Lumière", 2024, 17, WatchDraft(date, "First"))
                library.addWatch(id, WatchDraft(date, "Second"))
                library.addWatch(id, WatchDraft(null, "Unknown"))
                val history = library.entries.first().single().watches
                assertEquals(listOf("Second", "First", "Unknown"), history.map { it.note })
                library.editWatch(history[1].id, WatchDraft(LocalDate(2026, 6, 2), "Corrected"))
                val updated = library.entries.first().single()
                assertEquals(17, updated.rating)
                assertEquals(history[1].id, updated.watches.first().id)
                assertEquals(listOf("Corrected", "Second", "Unknown"), updated.watches.map { it.note })
                library.setRating(id, null)
                assertNull(library.entries.first().single().rating)
            }
        }
    }

    @Test
    fun liveQueryEmitsOnlyCompleteMovieAfterCommit() = runTest {
        withDatabase { path ->
            path.withLibrary { library ->
                val afterInsert = library.entries.first { snapshot ->
                    if (snapshot.isEmpty()) {
                        library.addMovie("Test", null, 18, WatchDraft(null, "Initial"))
                        false
                    } else {
                        true
                    }
                }
                assertEquals("Initial", afterInsert.single().watches.single().note)
                assertEquals(18, afterInsert.single().rating)
            }
        }
    }

    @Test
    fun invalidWritesDoNotChangeHistory() = runTest {
        withDatabase { path ->
            path.withLibrary { library ->
                val id = library.addMovie("Test", 2000, 10, null)
                assertFailsWith<SQLException> { library.addWatch("missing", WatchDraft(null)) }
                assertFailsWith<IllegalStateException> { library.setRating("missing", 10) }
                assertFailsWith<IllegalStateException> { library.editWatch("missing", WatchDraft(null)) }
                assertFailsWith<IllegalArgumentException> { library.setRating(id, 21) }
                assertEquals(10, library.entries.first().single().rating)
            }
        }
    }

    @Test
    fun failedInitialWatchRollsBackWholeMovie() = runTest {
        withDatabase { path ->
            path.withLibrary { library ->
                path.executeSql(
                    """CREATE TRIGGER reject_watch BEFORE INSERT ON viewing
                       BEGIN SELECT RAISE(ABORT, 'test'); END""",
                )
                assertFailsWith<SQLException> {
                    library.addMovie("Should roll back", 2024, 20, WatchDraft(null))
                }
            }
            path.executeSql("DROP TRIGGER reject_watch")
            path.withLibrary { library ->
                assertTrue(library.entries.first().isEmpty())
                library.addMovie("Valid", 2024, 20, null)
                assertEquals("Valid", library.entries.first().single().title)
            }
        }
    }

    @Test
    fun upgradesVersionOneAndPersistsEditsWithoutReplacingHistory() = runTest {
        withDatabase { path ->
            Files.createDirectories(path.parent)
            val oldSchema = checkNotNull(DesktopLibraryTest::class.java.getResource("/library-v1.sql")).readText()
            oldSchema.split(';').filter { it.isNotBlank() }.forEach { path.executeSql(it) }
            path.executeSql("INSERT INTO movie(id, title, release_year) VALUES ('m', 'Old', 2001)")
            path.executeSql("INSERT INTO personal_movie(movie_id, rating) VALUES ('m', 17)")
            path.executeSql("INSERT INTO viewing(id, movie_id, note) VALUES ('w', 'm', 'First')")

            path.withLibrary { library ->
                val original = library.entries.first().single()
                assertFalse(original.favorite)
                assertFalse(original.seenWithoutHistory)
                assertTrue(original.watched)
                assertEquals("Old", original.title)
                assertEquals(2001, original.year)
                library.setFavorite(original.id, true)
                library.editMovie(original.id, "  Corrected  ", 2002)
            }
            path.withLibrary { library ->
                val updated = library.entries.first().single()
                assertEquals("m", updated.id)
                assertTrue(updated.favorite)
                assertEquals("Corrected", updated.title)
                assertEquals(2002, updated.year)
                assertEquals(17, updated.rating)
                assertEquals("w", updated.watches.single().id)
                assertEquals("First", updated.watches.single().note)
            }
        }
    }

    @Test
    fun favoriteAndMovieEditsAffectOnlySelectedMovie() = runTest {
        withDatabase { path ->
            path.withLibrary { library ->
                val id = library.addMovie("Original", 2000, 10, null)
                library.addMovie("Other", 2001, null, null)
                library.setFavorite(id, true)
                library.editMovie(id, "Updated", null)
                val (other, updated) = library.entries.first()
                assertEquals("Other", other.title)
                assertFalse(other.favorite)
                assertTrue(updated.favorite)
                assertNull(updated.year)
                assertFailsWith<IllegalArgumentException> { library.editMovie(id, " ", 2000) }
                assertFailsWith<IllegalStateException> { library.editMovie("missing", "Title", null) }
                assertFailsWith<IllegalStateException> { library.setFavorite("missing", true) }
                library.setFavorite(id, false)
                assertEquals(updated.copy(favorite = false), library.entries.first().last())
            }
        }
    }

    @Test
    fun refusesNewerSchema() = runTest {
        withDatabase { path ->
            path.withLibrary { it.addMovie("Keep me", null, null, null) }
            path.executeSql("PRAGMA user_version = 9999")
            assertFailsWith<IllegalStateException> { openMediaLibrary(path) }
        }
    }
}
