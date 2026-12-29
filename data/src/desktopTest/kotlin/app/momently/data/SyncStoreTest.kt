package app.momently.data

import app.momently.media.*
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class SyncStoreTest {
    private val home = ServerProfile("one", ServerKind.JELLYFIN, "Home", "https://example.org", "s", "u", "Alice")
    private val other = home.copy(id = "two", userId = "b", username = "Bob")
    private val options = SyncOptions(remember = true, intervalMinutes = 15, pullFavorites = true)
    private val film = RemoteItem("1", MediaKind.MOVIE, "Film", 2001, favorite = false)
    private val show = RemoteItem("2", MediaKind.SERIES, "Show", favorite = false)
    private val success = SyncReport(1000, SyncOutcome.SUCCESS, 1, 0, 0)

    private fun withDatabase(block: suspend (Path) -> Unit) = runBlocking {
        val directory = Files.createTempDirectory("momently-sync")
        try {
            block(directory.resolve("library.db"))
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    private suspend fun <T> Path.open(block: suspend MediaLibrary.() -> T): T {
        val library = openMediaLibrary(this)
        return try {
            library.block()
        } finally {
            library.close()
        }
    }

    private suspend fun ServerStore.seed(vararg items: RemoteItem) {
        save(home)
        apply(home.id, "view", items.map { ImportChoice(it, null) })
        configure(home.id, options)
    }

    @Test
    fun independentConnectionsClaimOnlyOnceAndRejectReconfiguredOrExpiredOwners() = withDatabase { path ->
        path.open {
            servers.seed(film)
            val first = servers
            path.open {
                val second = servers
                val claims = coroutineScope {
                    listOf(first, second).map { async { it.claim(home.id, 100, manual = false) } }.awaitAll()
                }
                val owner = claims.filterNotNull().single()
                assertNull(first.claim(home.id, 120_099, manual = true))
                val next = assertNotNull(second.claim(home.id, 120_100, manual = false))
                val row = first.bindings(home.id).single()
                assertFailsWith<ServerFailure> { first.refresh(owner, row, film, 120_101) }
                assertFailsWith<ServerFailure> { first.finish(owner, success.copy(at = 120_102)) }
                first.configure(home.id, SyncOptions())
                assertFailsWith<ServerFailure> { second.refresh(next, row, film, 120_103) }
                assertFailsWith<ServerFailure> { second.finish(next, success.copy(at = 120_104)) }
                assertNull(first.claim(home.id, 120_105, manual = false))
                assertNotNull(first.claim(home.id, 120_105, manual = true))
            }
        }
    }

    @Test
    fun renewsLeaseAndResumesPastConflictAfterRestartWithoutLeakingJobData() = withDatabase { path ->
        val cursor = path.open {
            servers.seed(film, show)
            servers.save(other)
            val before = backup.exportJson()
            val claim = assertNotNull(servers.claim(home.id, 0, manual = false))
            val movie = servers.bindings(home.id).single { it.ref.kind == MediaKind.MOVIE }
            assertEquals(SyncChange.CONFLICT, servers.refresh(claim, movie, null, 110_000))
            assertNull(servers.claim(home.id, 125_000, manual = true))
            assertFailsWith<ServerFailure> { servers.refresh(claim, movie, film, 125_001) }
            servers.finish(claim, SyncReport(130_000, SyncOutcome.PAUSED, 1, 0, 1))
            assertEquals(before, backup.exportJson())
            assertEquals(SyncStatus(), servers.status(other.id))
            movie.cursorKey()
        }
        path.open {
            val saved = servers.status(home.id)
            assertEquals(options, saved.options)
            assertEquals(190_000L, saved.nextAt)
            assertNull(servers.claim(home.id, 189_999, manual = false))
            val resumed = assertNotNull(servers.claim(home.id, saved.nextAt, manual = false))
            assertEquals(cursor, resumed.cursor)
            val seriesRow = servers.bindings(home.id).single { it.ref.kind == MediaKind.SERIES }
            assertEquals(SyncChange.SAME, servers.refresh(resumed, seriesRow, show, 190_001))
            servers.finish(resumed, success.copy(at = 190_002))
            assertEquals(1_090_002L, servers.status(home.id).nextAt)
            // The resumed pass is clean but the earlier missing movie still needs review.
            assertEquals(1L, servers.status(home.id).unresolved)
            assertNull(assertNotNull(servers.claim(home.id, 190_003, manual = true)).cursor)
            servers.remove(home.id)
            assertEquals(SyncStatus(), servers.status(home.id))
            assertNull(servers.claim(home.id, 190_004, manual = true))
        }
    }

    @Test
    fun retriesAreBoundedAndTheRecentLogIsCappedPerAccount() = withDatabase { path ->
        path.open {
            servers.seed(film)
            var now = 0L
            repeat(22) { n ->
                val claim = assertNotNull(servers.claim(home.id, now, manual = false))
                servers.finish(claim, SyncReport(now, SyncOutcome.RETRY, n, 0, 0))
                now += minOf(60, 1 shl n) * 60_000L
                assertEquals(now, servers.status(home.id).nextAt)
            }
            assertEquals((21 downTo 2).toList(), servers.status(home.id).history.map { it.checked })
            for (outcome in listOf(SyncOutcome.AUTH, SyncOutcome.VAULT, SyncOutcome.FAILED)) {
                val claim = assertNotNull(servers.claim(home.id, now, manual = false))
                servers.finish(claim, success.copy(at = now, outcome = outcome))
                now += 900_000L
                assertEquals(now, servers.status(home.id).nextAt)
            }
        }
    }

    @Test
    fun autoPullChangesOnlyAgreedFavoritesAndPreservesHistoryAndNotes() = withDatabase { path ->
        path.open {
            servers.seed(film, show)
            val movieId = movies.entries.first().single().id
            movies.addWatch(movieId, WatchDraft(null, "Private"))
            movies.setRating(movieId, 17)
            series.editSeries(series.entries.first().single().id, SeriesDraft("Show", 19, note = "Keep"))
            val movie = movies.entries.first().single()
            val details = series.entries.first().single().details
            val claim = assertNotNull(servers.claim(home.id, 100, manual = false))
            for (row in servers.bindings(home.id).sortedBy { it.cursorKey() }) {
                val item = if (row.ref.kind == MediaKind.MOVIE) film else show
                val fresh = item.copy(favorite = true, played = false, positionTicks = 42)
                assertEquals(SyncChange.PULLED, servers.refresh(claim, row, fresh, 101))
            }
            assertEquals(movie.copy(favorite = true), movies.entries.first().single())
            assertEquals(details.copy(favorite = true), series.entries.first().single().details)
            assertTrue(servers.bindings(home.id).all { it.remoteFavorite == true && it.positionTicks == 42L })
        }
    }

    @Test
    fun togglingAwayAndBackStillInvalidatesBothFavoriteBaselines() = withDatabase { path ->
        path.open {
            servers.seed(film, show)
            val movie = movies.entries.first().single()
            val seriesEntry = series.entries.first().single()
            val original = servers.bindings(home.id).sortedBy { it.cursorKey() }
            for (value in listOf(true, false)) {
                movies.setFavorite(movie.id, value)
                series.editSeries(seriesEntry.id, seriesEntry.details.copy(favorite = value))
            }
            val claim = assertNotNull(servers.claim(home.id, 100, manual = false))
            for (row in original) {
                val item = if (row.ref.kind == MediaKind.MOVIE) film else show
                assertEquals(SyncChange.CONFLICT, servers.refresh(claim, row, item.copy(favorite = true), 101))
            }
            assertEquals(movie, movies.entries.first().single())
            assertEquals(seriesEntry, series.entries.first().single())
            assertTrue(servers.bindings(home.id).all { it.remoteFavorite == true && !it.localFavorite })
        }
    }

    @Test
    fun missingAndReusedIdsPersistOnlyOnTheAffectedLinksUntilRecovery() = withDatabase { path ->
        val sameIdShow = show.copy(id = film.id)
        val original = path.open {
            servers.seed(film, sameIdShow)
            val rows = servers.bindings(home.id).sortedBy { it.cursorKey() }
            servers.save(other)
            servers.apply(other.id, "films", listOf(ImportChoice(film, rows.first().ref.id)))
            val claim = assertNotNull(servers.claim(home.id, 100, manual = true))
            assertEquals(SyncChange.CONFLICT, servers.refresh(claim, rows.first(), null, 101))
            assertEquals(listOf(rows.first().copy(conflict = true)), servers.bindings(home.id).filter { it.conflict })
            val changed = sameIdShow.copy(title = "A different series")
            assertEquals(SyncChange.CONFLICT, servers.refresh(claim, rows.last(), changed, 102))
            servers.finish(claim, success.copy(checked = 2, conflicts = 2))
            rows
        }
        path.open {
            val flagged = servers.bindings(home.id).sortedBy { it.cursorKey() }
            assertEquals(original.map { it.copy(conflict = true) }, flagged)
            assertFalse(servers.bindings(other.id).single().conflict)
            assertFailsWith<ServerFailure> { servers.commitFavorite(original.first(), false, pull = false) }
            val next = assertNotNull(servers.claim(home.id, 1100, manual = true))
            assertEquals(SyncChange.SAME, servers.refresh(next, flagged.first(), film, 1101))
            servers.apply(home.id, "view", listOf(ImportChoice(sameIdShow, flagged.last().ref.id)))
            assertEquals(original, servers.bindings(home.id).sortedBy { it.cursorKey() })
            // An in-flight request from before re-linking must not revive the cleared marker.
            assertEquals(SyncChange.CONFLICT, servers.refresh(next, flagged.last(), null, 1102))
            assertFalse(servers.bindings(home.id).any { it.conflict })
        }
    }

    @Test
    fun conflictClearsOnlyOnFavoriteResolutionOrANewCleanSnapshot() = withDatabase { path ->
        path.open {
            servers.seed(film, show)
            servers.configure(home.id, options.copy(pullFavorites = false))
            val lease = assertNotNull(servers.claim(home.id, 100, manual = false))
            for (row in servers.bindings(home.id).sortedBy { it.cursorKey() }) {
                val item = if (row.ref.kind == MediaKind.MOVIE) film else show
                assertEquals(SyncChange.CONFLICT, servers.refresh(lease, row, item.copy(favorite = true), 101))
            }
            val flagged = servers.bindings(home.id).sortedBy { it.cursorKey() }
            assertTrue(flagged.all { it.conflict })
            servers.commitRating(flagged.first(), 15)
            assertTrue(servers.bindings(home.id).all { it.conflict })
            assertFailsWith<ServerFailure> { servers.commitFavorite(flagged.first(), true, pull = true) }
            servers.commitFavorite(flagged.first().copy(localRating = 15), true, pull = true)
            servers.commitFavorite(flagged.last(), false, pull = false)
            val clean = servers.bindings(home.id)
            assertTrue(clean.none { it.conflict })
            assertEquals(0L, servers.status(home.id).unresolved)
            assertTrue(clean.all { it.localFavorite == it.remoteFavorite })
        }
    }

    @Test
    fun watchedMovieRequiresLiveOptInAndPreservesPositionUntilTheServerSnapshotIsRefreshed() = withDatabase { path ->
        val optedIn = options.copy(syncWatched = true)
        path.open {
            servers.seed(film)
            val original = servers.bindings(home.id).single()
            val disabled = assertNotNull(servers.claim(home.id, 100, manual = true))
            assertFailsWith<ServerFailure> { servers.verifyWatched(disabled, original, 101) }
            assertFailsWith<ServerFailure> { servers.adoptWatched(disabled, original, null, 101) }
            servers.configure(home.id, optedIn)
            assertFailsWith<ServerFailure> { servers.verifyWatched(disabled, original, 102) }
            val lease = assertNotNull(servers.claim(home.id, 103, manual = false))
            movies.setPosition(original.ref.id, 123)
            assertFailsWith<ServerFailure> { servers.adoptWatched(lease, original, null, 104) }
            val row = original.copy(localPositionTicks = 123)
            assertFailsWith<ServerFailure> { servers.verifyWatched(lease.copy(profileId = other.id), row, 104) }
            servers.verifyWatched(lease, row, 119_000)
            servers.adoptWatched(lease, row, null, 130_000)
            val marked = row.copy(localPlayed = true)
            assertEquals(marked, servers.bindings(home.id).single())
            assertFailsWith<ServerFailure> { servers.adoptWatched(lease, marked, null, 130_001) }
            val refreshed = servers.refresh(lease, marked, film.copy(played = true), 130_002)
            assertEquals(SyncChange.SAME, refreshed)
            val completed = marked.copy(played = true)
            assertEquals(completed, servers.bindings(home.id).single())
            assertFailsWith<ServerFailure> { servers.verifyWatched(lease, completed, 130_003) }
            servers.finish(lease, success.copy(at = 130_004, watched = 1))
        }
        path.open {
            val status = servers.status(home.id)
            assertEquals(optedIn, status.options)
            assertEquals(1, status.history.single().watched)
            val movie = movies.entries.first().single()
            assertTrue(movie.seenWithoutHistory)
            assertTrue(movie.watches.isEmpty())
            assertEquals(123L, movie.positionTicks)
        }
    }

    @Test
    fun watchedEpisodeChecksLinkProgressHistoryAndLeaseAtCommitTime() = withDatabase { path ->
        path.open {
            servers.seed(show)
            val row = servers.bindings(home.id).single()
            val episode = RemoteEpisode("a", 0, 1, "Special", false, 600_000_000)
            servers.addEpisodes(row, listOf(episode, episode.copy(id = "b", number = 2)))
            val (first, second) = servers.watchedLinks(row)
            servers.configure(home.id, options.copy(syncWatched = true))
            val expired = assertNotNull(servers.claim(home.id, 0, manual = false))
            assertFailsWith<ServerFailure> { servers.adoptWatched(expired, row, first, 120_000) }
            val lease = assertNotNull(servers.claim(home.id, 120_001, manual = false))
            for (invalid in listOf(null, first.copy(remoteId = "b"), first.copy(title = "Other"), first.copy(local = second.local))) {
                assertFailsWith<ServerFailure> { servers.adoptWatched(lease, row, invalid, 120_002) }
            }
            series.saveProgress(row.ref.id, 0, 1, 9)
            assertFailsWith<ServerFailure> { servers.adoptWatched(lease, row, first, 120_003) }
            series.recordEpisode(row.ref.id, 0, 2, WatchDraft(null, "My note"))
            series.saveProgress(row.ref.id, 0, 2, second.local.progressMinutes)
            assertFailsWith<ServerFailure> { servers.adoptWatched(lease, row, second, 120_004) }
            val confirmed = servers.watchedLinks(row).last()
            servers.verifyWatched(lease, row, 120_004, confirmed)
            assertFailsWith<ServerFailure> { servers.verifyWatched(lease, row, 120_004, second) }
            assertFailsWith<ServerFailure> { servers.verifyWatched(lease, row, 120_004, confirmed.copy(remoteId = "a")) }
            val updated = servers.watchedLinks(row).first()
            servers.adoptWatched(lease, row, updated, 120_005)
            val (special, recorded) = series.entries.first().single().seasons.single().episodes
            assertTrue(special.seenWithoutHistory)
            assertTrue(special.watches.isEmpty())
            assertEquals(9, special.progressMinutes)
            assertFalse(recorded.seenWithoutHistory)
            assertEquals("My note", recorded.watches.single().note)
            servers.configure(home.id, options)
            assertFailsWith<ServerFailure> { servers.verifyWatched(lease, row, 120_006) }
        }
    }
}
