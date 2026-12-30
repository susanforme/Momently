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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

class SearchPagingTest {
    // Verify that only a cold search reads the generated document projection.
    private class Probe(private val driver: SqlDriver) : SqlDriver by driver {
        var queries = 0
        var rows = 0

        override fun <R> executeQuery(
            identifier: Int?, sql: String, mapper: (SqlCursor) -> QueryResult<R>,
            parameters: Int, binders: (SqlPreparedStatement.() -> Unit)?,
        ): QueryResult<R> {
            queries++
            rows = 0
            return driver.executeQuery(identifier, sql, { cursor ->
                mapper(object : SqlCursor by cursor {
                    override fun next() = cursor.next().also { if (it.value) rows++ }
                })
            }, parameters, binders)
        }
    }

    private fun seed(path: Path, perKind: Int = 2500) {
        val script = """
            CREATE TEMP TABLE seed AS
            WITH RECURSIVE ids(n) AS (VALUES(1) UNION ALL SELECT n + 1 FROM ids WHERE n < $perKind)
            SELECT n, printf('%05d', n) AS id, (CASE n % 2 WHEN 0 THEN 'Moon' ELSE 'moon' END) || ' 月海 ' || (n % 37) AS title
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
    fun boundedResultsMatchTheFullLibraryWithoutRereadingTheDatabase() = runBlocking {
        val dir = Files.createTempDirectory("momently-paged-search")
        val path = dir.resolve("library.db")
        try {
            val raw = JdbcSqliteDriver(url = "jdbc:sqlite:$path", properties = java.util.Properties(),
                schema = MomentlyDatabase.Schema)
            Probe(raw).use { probe ->
                val database = MomentlyDatabase(probe)
                seed(path)
                val all = SearchFilter()
                val index = MediaSearch(database)
                index.pages("moon", all, 50).first()
                val (full, fullTime) = measureTimedValue { index.pages("moon", all, Int.MAX_VALUE).first().hits }
                assertEquals(10_000, full.size)
                assertEquals(10_000, probe.rows)
                val queries = probe.queries
                val (first, pageTime) = measureTimedValue { index.pages("moon", all, 50).first() }
                println("10,000 mixed entries, full results $fullTime, first 50 + sentinel $pageTime")
                assertEquals(queries, probe.queries)
                assertEquals(SearchPage(full.take(50), true), first)
                assertEquals(SearchPage(full.take(100), true), index.pages("月", all, 100).first())
                assertEquals(queries, probe.queries)
                val second = index.pages("moon", all, 50, first.hits.last()).first()
                assertEquals(full.subList(50, 100), second.hits)
                assertTrue(second.hasMore)
                val movies = SearchFilter(kinds = setOf(MediaKind.MOVIE), favoritesOnly = true,
                    activityFrom = LocalDate(2024, 1, 1), statuses = setOf(SearchStatus.MOVIE_WATCHED))
                val filtered = full.filter { it.kind == MediaKind.MOVIE && it.favorite }
                assertEquals(SearchPage(filtered, false), index.pages("", movies, filtered.size).first())
                assertEquals(SearchPage(filtered.take(50), true), index.pages("moON", movies, 50).first())
                assertEquals(queries, probe.queries)
                assertEquals(SearchPage(emptyList(), false), index.pages("", all, 50).first())
                assertFailsWith<IllegalArgumentException> { index.pages("moon", all, 0) }
                index.close()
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

    // The opt-in larger fixture keeps mobile CI independent of a desktop benchmark.
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun mixedLibrariesMatchAnIndependentOracleWithStableCursors() = runBlocking {
        val sizes = if (System.getenv("MOMENTLY_SEARCH_BENCH") == "1") listOf(10_000, 100_000) else listOf(1000)
        for (size in sizes) {
            val dir = Files.createTempDirectory("momently-search-mixed")
            val path = dir.resolve("mixed.db")
            fun open() = JdbcSqliteDriver(url = "jdbc:sqlite:$path", properties = java.util.Properties(),
                schema = MomentlyDatabase.Schema)
            try {
                open().close()
                seed(path, size / 4)
                val (driver, startup) = measureTimedValue { open() }
                driver.use {
                    val db = MomentlyDatabase(it)
                    val index = MediaSearch(db)
                    val all = SearchFilter()
                    val (initial, cold) = measureTimedValue { index.pages("月", all, 50).first() }
                    val (arrays, units) = index.metrics()
                    println("SEARCH N=$size open=$startup cold=$cold postingBytes=$arrays utf16Units=$units")
                    val oracle = DriverManager.getConnection("jdbc:sqlite:$path").use { connection ->
                        connection.createStatement().use { statement ->
                            statement.executeQuery("""
                                SELECT id, title FROM (
                                    SELECT 'MOVIE' kind, id, title FROM movie
                                    UNION ALL SELECT 'GAME', id, title FROM game_entry
                                    UNION ALL SELECT 'SERIES', id, title FROM tv_series
                                    UNION ALL SELECT 'MUSIC', id, title FROM music_song
                                ) ORDER BY title COLLATE NOCASE, kind, id
                            """).use { cursor ->
                                buildList { while (cursor.next()) add(cursor.getString(1) to cursor.getString(2)) }
                            }
                        }
                    }
                    assertEquals(size, oracle.size)
                    assertEquals(oracle.take(50).map { it.first }, initial.hits.map { it.id })
                    val next = index.pages("月", all, 50, initial.hits.last()).first()
                    assertEquals(oracle.subList(50, 100).map { it.first }, next.hits.map { it.id })
                    val typed = withTimeout(5000) {
                        flowOf("m", "mo", "moo", "moon", "moon 月海 36").flatMapLatest { text ->
                            index.pages(text, all, 50).map { text to it }
                        }.first { it.first == "moon 月海 36" }
                    }
                    assertEquals(oracle.filter { it.second.endsWith(" 36") }.take(50).map { it.first },
                        typed.second.hits.map { it.id })
                    for (term in listOf("月", "月海", "oN 月海", "Moon 月海 36", "solo", "not-present")) {
                        val expected = oracle.filter { it.second.contains(term, ignoreCase = true) }.map { it.first }
                        val (full, elapsed) = measureTimedValue { index.pages(term, all, Int.MAX_VALUE).first() }
                        assertEquals(expected, full.hits.map { it.id })
                        val timings = List(25) {
                            val (page, duration) = measureTimedValue { index.pages(term, all, 50).first() }
                            assertEquals(expected.take(50), page.hits.map { it.id })
                            assertEquals(expected.size > 50, page.hasMore)
                            duration
                        }.drop(5).sorted()
                        println("SEARCH N=$size term=$term hits=${expected.size} full=$elapsed page50p95=${timings[18]}")
                    }
                    val (changed, edit) = measureTimedValue {
                        db.libraryQueries.updateMovie("Renamed 旧城", 2014L, "m00001")
                        index.pages("旧城", all, 50).first()
                    }
                    assertEquals("m00001", changed.hits.single().id)
                    println("SEARCH N=$size editAndVisible=$edit")
                    index.close()
                }
            } finally {
                dir.toFile().deleteRecursively()
            }
        }
    }
}
