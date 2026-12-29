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
        val library = openMovieLibrary(this)
        try {
            block(library)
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
                assertTrue(library.movies.first().isEmpty())
                library.addMovie(" 远岸 ", 2024, 0, WatchDraft(null, "First"))
                library.addMovie("秋灯", null, null, null)
            }
            assertTrue(Files.isRegularFile(path))
            path.withLibrary { library ->
                val movies = library.movies.first()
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
    fun rewatchAndCorrectionPreserveIdentityAndRating() = runTest {
        withDatabase { path ->
            path.withLibrary { library ->
                val date = LocalDate(2026, 6, 1)
                val id = library.addMovie("Lumière", 2024, 17, WatchDraft(date, "First"))
                library.addWatch(id, WatchDraft(date, "Second"))
                library.addWatch(id, WatchDraft(null, "Unknown"))
                val history = library.movies.first().single().watches
                assertEquals(listOf("Second", "First", "Unknown"), history.map { it.note })
                library.editWatch(history[1].id, WatchDraft(LocalDate(2026, 6, 2), "Corrected"))
                val updated = library.movies.first().single()
                assertEquals(17, updated.rating)
                assertEquals(history[1].id, updated.watches.first().id)
                assertEquals(listOf("Corrected", "Second", "Unknown"), updated.watches.map { it.note })
                library.setRating(id, null)
                assertNull(library.movies.first().single().rating)
            }
        }
    }

    @Test
    fun liveQueryEmitsOnlyCompleteMovieAfterCommit() = runTest {
        withDatabase { path ->
            path.withLibrary { library ->
                val afterInsert = library.movies.first { snapshot ->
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
                assertEquals(10, library.movies.first().single().rating)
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
                assertTrue(library.movies.first().isEmpty())
                library.addMovie("Valid", 2024, 20, null)
                assertEquals("Valid", library.movies.first().single().title)
            }
        }
    }

    @Test
    fun refusesNewerSchema() = runTest {
        withDatabase { path ->
            path.withLibrary { it.addMovie("Keep me", null, null, null) }
            path.executeSql("PRAGMA user_version = 9999")
            assertFailsWith<IllegalStateException> { openMovieLibrary(path) }
        }
    }
}
