package app.momently.data

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.momently.db.MomentlyDatabase
import app.momently.media.*
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import kotlin.test.*
import kotlin.time.measureTimedValue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

class SearchPagingTest {
    // Inspect the real generated query, including expanded IN lists, without copying it into the fixture.
    private class Probe(private val driver: SqlDriver) : SqlDriver by driver {
        var rows = 0
        var explain = false

        override fun <R> executeQuery(
            identifier: Int?, sql: String, mapper: (SqlCursor) -> QueryResult<R>,
            parameters: Int, binders: (SqlPreparedStatement.() -> Unit)?,
        ): QueryResult<R> {
            if (explain) {
                explain = false
                driver.executeQuery(null, "EXPLAIN QUERY PLAN $sql", { cursor ->
                    while (cursor.next().value) println(cursor.getString(3))
                    QueryResult.Value(Unit)
                }, parameters, binders).value
            }
            rows = 0
            return driver.executeQuery(identifier, sql, { cursor ->
                mapper(object : SqlCursor by cursor {
                    override fun next() = cursor.next().also { if (it.value) rows++ }
                })
            }, parameters, binders)
        }
    }

    private fun seed(path: Path) {
        val script = """
            CREATE TEMP TABLE seed AS
            WITH RECURSIVE ids(n) AS (VALUES(1) UNION ALL SELECT n + 1 FROM ids WHERE n < 2500)
            SELECT n, printf('%05d', n) AS id, (CASE n % 2 WHEN 0 THEN 'Moon' ELSE 'moon' END) || ' 月 ' || (n % 37) AS title
            FROM ids;
            INSERT INTO movie(id, title, release_year) SELECT 'm' || id, title, 2000 + n % 20 FROM seed;
            INSERT INTO personal_movie(movie_id,rating,favorite) SELECT 'm' || id, n % 21, n % 2 FROM seed;
            INSERT INTO game_entry(id,title,platform,edition,play_status,prior_minutes,rating,favorite,notes)
            SELECT 'g' || id, title, 'PC', '', 'PLAYING', 0, n % 21, n % 2, '' FROM seed;
            INSERT INTO tv_series(id, title) SELECT 's' || id, title FROM seed;
            INSERT INTO personal_series(series_id, rating, favorite, note) SELECT 's' || id, n % 21, n % 2, '' FROM seed;
            INSERT INTO music_artist VALUES('a', 'Ada');
            INSERT INTO music_song(id,artist_id,title) SELECT 't' || id,'a',title FROM seed;
            INSERT INTO music_record(song_id,rating,favorite,note) SELECT 't' || id, n % 21, n % 2, '' FROM seed;
            INSERT INTO viewing(id,movie_id,watched_on,note) SELECT 'w' || id,'m' || id,'2024-01-01','' FROM seed;
            INSERT INTO custom_field SELECT 'GAME','g' || id,'Mode','solo' FROM seed WHERE n % 2 = 1;
            INSERT INTO media_tag SELECT 'MUSIC','t' || id,'Night' FROM seed WHERE n % 3 = 1;
        """.trimIndent()
        DriverManager.getConnection("jdbc:sqlite:$path").use { connection ->
            connection.createStatement().use { statement ->
                script.split(';').filter { it.isNotBlank() }.forEach { statement.execute(it) }
            }
        }
    }

    @Test
    fun boundedResultsMatchTheFullLibraryAndOnlyReadOneExtraRow() = runBlocking {
        val dir = Files.createTempDirectory("momently-paged-search")
        val path = dir.resolve("library.db")
        try {
            val raw = JdbcSqliteDriver(url = "jdbc:sqlite:$path", properties = java.util.Properties(),
                schema = MomentlyDatabase.Schema)
            Probe(raw).use { probe ->
                val database = MomentlyDatabase(probe)
                seed(path)
                val all = SearchFilter()
                probe.explain = true
                database.searchMediaPage("moon", all, 50).first()
                val (full, fullTime) = measureTimedValue { database.searchMedia("moon", all).first() }
                assertEquals(10_000, full.size)
                assertEquals(10_000, probe.rows)
                val (first, pageTime) = measureTimedValue { database.searchMediaPage("moon", all, 50).first() }
                println("10,000 mixed entries, full results $fullTime, first 50 + sentinel $pageTime")
                assertEquals(51, probe.rows)
                assertEquals(SearchPage(full.take(50), true), first)
                assertEquals(SearchPage(full.take(100), true), database.searchMediaPage("月", all, 100).first())
                assertEquals(101, probe.rows)
                val movies = SearchFilter(kinds = setOf(MediaKind.MOVIE), favoritesOnly = true,
                    activityFrom = LocalDate(2024, 1, 1), statuses = setOf(SearchStatus.MOVIE_WATCHED))
                val filtered = full.filter { it.kind == MediaKind.MOVIE && it.favorite }
                assertEquals(SearchPage(filtered, false), database.searchMediaPage("", movies, filtered.size).first())
                assertEquals(SearchPage(filtered.take(50), true), database.searchMediaPage("moON", movies, 50).first())
                assertEquals(51, probe.rows)
                assertEquals(SearchPage(emptyList(), false), database.searchMediaPage("", all, 50).first())
                assertFailsWith<IllegalArgumentException> { database.searchMediaPage("moon", all, 0) }
                Unit
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun newPrefixReflectsInsertAndTrashBetweenRequestsWithoutSkippedOrDuplicateRows() = runBlocking {
        val dir = Files.createTempDirectory("momently-paging-updates")
        val library = openMediaLibrary(dir.resolve("library.db"))
        try {
            val filter = SearchFilter()
            val last = library.movies.addMovie("B %_", null, null, null)
            val first = library.movies.addMovie("A %_", null, null, null)
            library.movies.addMovie("A no wildcards", null, null, null)
            assertEquals(first, library.searchPage("%_", filter, 1).first().hits.single().id)
            val added = library.games.saveGame(null, GameDraft("0 %_"))
            assertEquals(listOf(added, first), library.searchPage("%_", filter, 2).first().hits.map { it.id })
            library.management.trash(setOf(MediaRef(MediaKind.MOVIE, first)))
            val now = library.searchPage("%_", filter, 2).first()
            assertEquals(listOf(added, last), now.hits.map { it.id })
            assertFalse(now.hasMore)
        } finally {
            library.close()
            dir.toFile().deleteRecursively()
        }
    }
}
