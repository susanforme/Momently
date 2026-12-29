package app.momently.data

import app.momently.media.*
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class SearchHistoryTest {
    @Test
    fun onlyExplicitQueriesAreKeptInRecencyOrderAndNeverExported() = runBlocking {
        val root = Files.createTempDirectory("momently-history")
        val path = root.resolve("library.db")
        var library = openMediaLibrary(path)
        try {
            val store = library.searchHistory
            assertEquals(SearchHistory(false, emptyList()), store.history.first())
            assertFalse(store.record("private query"))
            store.setEnabled(true)
            library.movies.addMovie("Moonrise", null, null, null)
            library.searchPage("Unconfirmed", SearchFilter(), 50).first()
            assertEquals(SearchHistory(true, emptyList()), store.history.first())
            for (n in 1..17) assertTrue(store.record("Local search $n"))
            assertTrue(store.record("   LOCAL   search  5   "))
            assertTrue(store.record("三体"))
            val expected = listOf("三体", "LOCAL search 5") + (17 downTo 6).map { "Local search $it" } + "Local search 4"
            val state = store.history.first()
            assertEquals(expected, state.terms)
            assertEquals(SEARCH_HISTORY_LIMIT, expected.size)
            assertEquals(listOf("LOCAL search 5"), state.suggestions("Cal   SEarch 5"))
            assertEquals(listOf("三体"), state.suggestions("体"))
            val json = library.backup.exportJson()
            assertFalse(json.contains("local search", ignoreCase = true))
            assertFalse(json.contains("三体"))
            library.close()
            library = openMediaLibrary(path)
            val reopened = library.searchHistory
            assertEquals(state, reopened.history.first())
            reopened.remove("local search 5")
            assertEquals(expected - "LOCAL search 5", reopened.history.first().terms)
            reopened.clear()
            assertEquals(SearchHistory(true, emptyList()), reopened.history.first())
            assertTrue(reopened.record("Temporary"))
            reopened.setEnabled(false)
            assertFalse(reopened.record("Do not retain"))
            assertEquals(SearchHistory(false, emptyList()), reopened.history.first())
            reopened.setEnabled(true)
            assertTrue(reopened.history.first().terms.isEmpty())
            val restored = openMediaLibrary(root.resolve("other.db"))
            try {
                restored.backup.restore(json)
                assertEquals(SearchHistory(false, emptyList()), restored.searchHistory.history.first())
            } finally {
                restored.close()
            }
        } finally {
            library.close()
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun sensitiveTermsNeverReachSqlAndRevocationIsCheckedAcrossOpenConnections() = runBlocking {
        val root = Files.createTempDirectory("momently-history-privacy")
        val path = root.resolve("library.db")
        val library = openMediaLibrary(path)
        val second = openMediaLibrary(path)
        try {
            val store = library.searchHistory
            store.setEnabled(true)
            for (term in listOf(
                "", "  ", "x".repeat(81), "line\nbreak", "https://example.test/?token=secret", "example.org",
                "www.test.net", "user@domain.test", "192.0.2.1", "/private/path", "C:\\Users\\private",
                "Authorization Bearer abc", "password hunter2", "API key abc", "x-emby-token 123",
                "user:secret", "name=key", "令牌 abc", "abcDEF0123456789", "ghp_abcdef", "0123456789",
                "e098fb88-36cf-4678-88f7-28ce94c6fa6f",
            )) assertFalse(store.record(term))
            DriverManager.getConnection("jdbc:sqlite:$path").use { connection ->
                connection.createStatement().use { statement ->
                    statement.executeQuery("SELECT count(*) FROM search_history_entry").use { rows ->
                        assertTrue(rows.next())
                        assertEquals(0, rows.getInt(1))
                    }
                }
            }
            assertTrue(store.record("Half-Life 2"))
            assertEquals(listOf("Half-Life 2"), second.searchHistory.history.first().terms)
            second.searchHistory.setEnabled(false)
            assertFalse(store.record("stale consent"))
            assertEquals(SearchHistory(false, emptyList()), store.history.first())
        } finally {
            second.close()
            library.close()
            root.toFile().deleteRecursively()
        }
    }
}
