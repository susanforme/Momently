package app.momently.data

import app.momently.media.*
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

class FileMergeTest {
    private val date = LocalDate(2025, 2, 8)

    private fun devices(test: suspend (MediaLibrary, MediaLibrary, Path) -> Unit) = runBlocking {
        val folder = Files.createTempDirectory("momently-file-merge")
        val local = openMediaLibrary(folder.resolve("local.db"))
        val other = openMediaLibrary(folder.resolve("other.db"))
        try {
            test(local, other, folder.resolve("shared"))
        } finally {
            local.close()
            other.close()
            folder.toFile().deleteRecursively()
        }
    }

    private suspend fun MediaLibrary.plan(json: String, policy: MatchPolicy = MatchPolicy()) =
        assertNotNull(backup.review(json).merge)(policy)

    @Test
    fun identicalActivityValuesDoNotConflateIndependentEventsAndReplayIsIdempotent() = devices { a, b, _ ->
        val movie = a.movies.addMovie("Film", 2004, null, null)
        val game = a.games.saveGame(null, GameDraft("Game"))
        val show = a.series.addSeries(SeriesDraft("Show"))
        val song = a.music.addSong(SongDraft("Song", "Artist"))
        suspend fun MediaLibrary.record() {
            movies.addWatch(movie, WatchDraft(date))
            games.logSession(game, date, 20)
            series.recordEpisode(show, 1, 1, WatchDraft(date))
            music.logListen(song, date, "")
        }
        a.record()
        val initial = a.backup.exportJson()
        assertNull(b.backup.review(initial).merge)
        b.backup.restore(initial)
        a.record()
        b.record()
        val file = b.backup.exportJson(includeArtwork = true)
        val review = a.plan(file).review(emptyMap())
        assertTrue(review.conflicts.isEmpty())
        assertEquals(8, a.backup.preview(a.backup.exportJson()).events)
        val result = review.confirm(emptyMap())
        assertEquals(12, result.events)
        assertEquals(60L, a.games.games.first().single().totalMinutes)
        val replay = a.plan(file).review(emptyMap())
        assertTrue(replay.conflicts.isEmpty())
        assertTrue(replay.changes.isEmpty())
        assertEquals(12, replay.confirm(emptyMap()).events)
    }

    @Test
    fun staleSnapshotOrUnresolvedConflictCannotApplyEvenIndependentChanges() = devices { a, b, _ ->
        val id = a.movies.addMovie("Film", 2004, 12, null)
        b.backup.restore(a.backup.exportJson())
        b.movies.setRating(id, 19)
        b.movies.addWatch(id, WatchDraft(date))
        val file = b.backup.exportJson()
        val plan = a.plan(file)
        val review = plan.review(emptyMap())
        val key = review.conflicts.single().key
        val before = a.backup.exportJson()
        assertFailsWith<IllegalArgumentException> { review.confirm(emptyMap()) }
        assertEquals(before, a.backup.exportJson())
        a.movies.setRating(id, 14)
        val updated = a.backup.exportJson()
        assertFailsWith<ImportChangedException> { plan.review(emptyMap()) }
        assertFailsWith<ImportChangedException> { review.confirm(mapOf(key to true)) }
        assertEquals(updated, a.backup.exportJson())
        val retry = a.plan(file).review(emptyMap())
        retry.confirm(mapOf(retry.conflicts.single().key to true))
        val film = a.movies.entries.first().single()
        assertEquals(19, film.rating)
        assertEquals(1, film.watches.size)
    }

    @Test
    fun metadataOnlyMatchesRequireOptInAndRememberConfirmedAliases() = devices { a, b, _ ->
        val local = a.movies.addMovie("Sea", 2001, null, WatchDraft(date))
        val remote = b.movies.addMovie("Sea", 2001, null, WatchDraft(date))
        val file = b.backup.exportJson()
        val plan = a.plan(file)
        assertEquals(remote, plan.pairs.single().second.id)
        assertTrue(a.plan(file, MatchPolicy(MatchMode.STRICT)).pairs.isEmpty())
        assertTrue(plan.review(emptyMap()).changes.any { it.field == "movies" })
        val source = MediaRef(MediaKind.MOVIE, remote)
        assertFailsWith<IllegalArgumentException> { plan.review(mapOf(source to source)) }
        val review = plan.review(mapOf(source to MediaRef(MediaKind.MOVIE, local)))
        assertTrue(review.conflicts.isEmpty())
        assertEquals(1, review.confirm(emptyMap()).movies)
        b.movies.addWatch(remote, WatchDraft(date))
        val next = a.plan(b.backup.exportJson())
        assertTrue(next.pairs.isEmpty())
        next.review(emptyMap()).confirm(emptyMap())
        val movie = a.movies.entries.first().single()
        assertEquals(local, movie.id)
        assertEquals(3, movie.watches.size)
    }

    @Test
    fun pairingIdenticalRecordsIsReviewableEvenWithoutActivity() = devices { a, b, _ ->
        val local = a.movies.addMovie("Sea", 2001, null, null)
        val other = b.movies.addMovie("Sea", 2001, null, null)
        val file = b.backup.exportJson()
        val pair = mapOf(MediaRef(MediaKind.MOVIE, other) to MediaRef(MediaKind.MOVIE, local))
        val first = a.plan(file).review(pair)
        assertTrue(first.changes.any { it.field == "workAliases" })
        first.confirm(emptyMap())
        val replay = a.plan(file)
        assertTrue(replay.pairs.isEmpty())
        assertTrue(replay.review(emptyMap()).changes.isEmpty())
    }

    @Test
    fun vaultReviewPairsIndependentWorksAndPreservesEachDevicesLocalId() = devices { a, b, dir ->
        val config = VaultSettings(location = dir.toString(), password = "Shared password!")
        val left = a.movies.addMovie("Sea", 2001, null, WatchDraft(date))
        val right = b.movies.addMovie("Sea", 2001, null, WatchDraft(date))
        val first = assertNotNull(a.backup.vault)
        val second = assertNotNull(b.backup.vault)
        first.sync(config).confirm(emptySet())
        val plan = assertNotNull(second.sync(config, MatchPolicy()).matching)
        val choice = mapOf(MediaRef(MediaKind.MOVIE, left) to MediaRef(MediaKind.MOVIE, right))
        val review = plan.review(choice)
        assertNull(review.matching)
        review.confirm(emptySet())
        val followUp = first.sync(config)
        assertNull(followUp.matching)
        followUp.confirm(emptySet())
        assertEquals(left, a.movies.entries.first().single().id)
        assertEquals(right, b.movies.entries.first().single().id)
        assertEquals(2, a.movies.entries.first().single().watches.size)
        assertEquals(2, b.movies.entries.first().single().watches.size)
    }
}
