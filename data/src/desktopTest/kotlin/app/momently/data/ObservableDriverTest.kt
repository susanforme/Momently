package app.momently.data

import app.cash.sqldelight.Query
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

class ObservableDriverTest {
    @Test
    fun committedWorkerPullsReachActiveShelvesBeforeTheRunFinishes() = runBlocking {
        val folder = Files.createTempDirectory("momently-observers")
        val file = folder.resolve("shared.db")
        val ui = openMediaLibrary(file)
        try {
            val worker = openMediaLibrary(file)
            try {
                val profile = ServerProfile("h", ServerKind.EMBY, "Home", "https://example.org", "s", "u", "Ada")
                val items = listOf(
                    RemoteItem("m", MediaKind.MOVIE, "Movie", favorite = false),
                    RemoteItem("s", MediaKind.SERIES, "Series", favorite = false),
                )
                val store = worker.servers
                store.save(profile)
                store.apply(profile.id, "films", items.map { ImportChoice(it, null) })
                store.configure(profile.id, SyncOptions(remember = true, intervalMinutes = 15, pullFavorites = true))
                val lease = assertNotNull(store.claim(profile.id, 100, manual = false))
                withTimeout(10_000) {
                    val movieReady = CompletableDeferred<Unit>()
                    val seriesReady = CompletableDeferred<Unit>()
                    val movie = async {
                        ui.movies.entries.first {
                            if (!it.single().favorite) movieReady.complete(Unit)
                            it.single().favorite
                        }.single()
                    }
                    val series = async {
                        ui.series.entries.first {
                            if (!it.single().details.favorite) seriesReady.complete(Unit)
                            it.single().details.favorite
                        }.single()
                    }
                    movieReady.await()
                    seriesReady.await()
                    for (row in store.bindings(profile.id).sortedBy { it.cursorKey() }) {
                        val fresh = items.single { it.id == row.remoteId }.copy(favorite = true)
                        assertEquals(SyncChange.PULLED, store.refresh(lease, row, fresh, 101))
                    }
                    assertTrue(movie.await().favorite)
                    assertTrue(series.await().details.favorite)
                }
                store.finish(lease, SyncReport(102, SyncOutcome.PAUSED, 2, 2, 0))
            } finally {
                worker.close()
            }
            val movie = ui.movies.entries.first().single()
            ui.movies.setFavorite(movie.id, false)
            assertFalse(ui.movies.entries.first().single().favorite)
        } finally {
            ui.close()
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun noticesAreScopedDeduplicatedAndDetachedOnClose() {
        fun open(file: String) = ObservableDriver(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY), file)
        val worker = open("one")
        val ui = open("one")
        val other = open("two")
        try {
            var notices = 0
            val listener = Query.Listener { notices++ }
            ui.addListener("movie", "personal_movie", listener = listener)
            other.notifyListeners("movie")
            worker.notifyListeners("tv_series")
            assertEquals(0, notices)
            worker.notifyListeners("movie", "personal_movie")
            assertEquals(1, notices)
            ui.removeListener("movie", listener = listener)
            worker.notifyListeners("movie")
            assertEquals(1, notices)
            ui.notifyListeners("personal_movie")
            assertEquals(2, notices)
            ui.close()
            worker.notifyListeners("personal_movie")
            assertEquals(2, notices)
        } finally {
            ui.close()
            worker.close()
            other.close()
        }
    }
}
