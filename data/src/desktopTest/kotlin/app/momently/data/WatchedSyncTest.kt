package app.momently.data

import app.momently.data.servers.ManagedServers
import app.momently.data.servers.ServerApi
import app.momently.data.servers.ServerSession
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class WatchedSyncTest {
    private class Fixture(val library: MediaLibrary) : ServerApi {
        val manager = ManagedServers(library.servers, { this })
        lateinit var profile: ServerProfile
        var remote = RemoteItem("film", MediaKind.MOVIE, "Movie", favorite = false, played = false, positionTicks = 0)
        var rows = listOf(
            RemoteEpisode("first", 1, 1, "First", false, 0),
            RemoteEpisode("second", 1, 2, "Second", false, 0),
        )
        val pages = mutableListOf<Int>()
        val writes = mutableListOf<String>()
        var blocked: ServerError? = null
        var readError: ServerError? = null
        var acknowledge = true

        override suspend fun authenticate(
            id: String, name: String, baseUrl: String, username: String, password: String,
        ) = ServerSession(
            ServerProfile(id, ServerKind.JELLYFIN, name, baseUrl, "server", username, username),
            "test", "session",
        )

        override suspend fun logout(session: ServerSession) = Unit
        override suspend fun views(session: ServerSession): List<ServerView> = error("Unexpected library scan")
        override suspend fun items(session: ServerSession, viewId: String, offset: Int): ServerPage = error("Unexpected import")
        override suspend fun favorite(session: ServerSession, remoteId: String, value: Boolean) = error("Unexpected favorite")

        override suspend fun item(session: ServerSession, remoteId: String): RemoteItem {
            assertEquals(remote.id, remoteId)
            readError?.let { throw ServerFailure(it) }
            return remote
        }

        override suspend fun episodes(session: ServerSession, seriesId: String, offset: Int): EpisodePage {
            assertEquals("show", seriesId)
            pages += offset
            return EpisodePage(listOf(rows[offset]), (offset + 1).takeIf { it < rows.size }, rows.size)
        }

        override suspend fun markPlayed(session: ServerSession, remoteId: String) {
            assertEquals(profile, session.profile)
            blocked?.let { throw ServerFailure(it) }
            writes += remoteId
            if (!acknowledge) return
            if (remote.kind == MediaKind.MOVIE) {
                assertEquals(remote.id, remoteId)
                remote = remote.copy(played = true)
            } else {
                assertTrue(rows.any { it.id == remoteId }, "Never mark an entire series")
                rows = rows.map { if (it.id == remoteId) it.copy(played = true) else it }
            }
        }

        suspend fun link(show: Boolean = false): String {
            profile = manager.login(ServerKind.JELLYFIN, "Home", "https://media.invalid", "Alice", "synthetic")
            if (show) remote = remote.copy(id = "show", kind = MediaKind.SERIES, title = "Series")
            library.servers.apply(profile.id, "view", listOf(ImportChoice(remote, null)))
            val binding = library.servers.bindings(profile.id).single()
            if (show) assertEquals(rows.size, library.servers.addEpisodes(binding, rows))
            return binding.ref.id
        }

        suspend fun preview() = manager.previewWatched(profile)

        suspend fun confirm(preview: WatchedPreview, ids: Set<String> = preview.items.map { it.id }.toSet()) =
            manager.confirmWatched(profile, preview, ids)

        suspend fun scan() {
            val report = manager.runSync(profile)
            assertEquals(SyncOutcome.SUCCESS, report.outcome)
            assertEquals(0, report.conflicts)
            assertEquals(0L, manager.status(profile).unresolved)
        }
    }

    private suspend fun stale(block: suspend () -> Unit) {
        assertEquals(ServerError.STALE, assertFailsWith<ServerFailure> { block() }.reason)
    }

    private fun withLibrary(test: suspend Fixture.() -> Unit) = runBlocking {
        val directory = Files.createTempDirectory("momently-watched")
        try {
            val fixture = Fixture(openMediaLibrary(directory.resolve("library.db")))
            try {
                withTimeout(15_000) { fixture.test() }
            } finally {
                fixture.manager.close()
                fixture.library.close()
            }
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun moviePushRequiresExplicitConsentAndAConfirmedZeroResumePoint() = withLibrary {
        val movieId = link()
        library.movies.addWatch(movieId, WatchDraft(null, "Local viewing"))
        val original = library.movies.entries.first().single()
        scan()
        for (ticks in listOf(600_000_000L, null)) {
            remote = remote.copy(positionTicks = ticks)
            assertTrue(preview().items.isEmpty())
        }
        remote = remote.copy(played = null, positionTicks = 0)
        assertTrue(preview().items.isEmpty())
        remote = remote.copy(played = false)
        val batch = preview()
        assertEquals(SyncDirection.PUSH, batch.items.single().direction)
        assertTrue(writes.isEmpty())
        assertEquals(original, library.movies.entries.first().single())
        assertEquals(WatchedResult(1, 0), confirm(batch))
        stale { confirm(batch) }
        scan()
        assertTrue(preview().items.isEmpty())
        assertEquals(listOf("film"), writes)
        assertEquals(original, library.movies.entries.first().single())
    }

    @Test
    fun reviewCannotCrossAccountsBeForgedOrBeReusedAfterSkippingAll() = withLibrary {
        library.movies.setSeenWithoutHistory(link(), true)
        val bob = manager.login(ServerKind.JELLYFIN, "Home", "https://media.invalid", "Bob", "synthetic")
        val aliceBatch = preview()
        stale { manager.confirmWatched(bob, aliceBatch, setOf(aliceBatch.items.single().id)) }
        stale { confirm(WatchedPreview(aliceBatch.items)) }
        val next = preview()
        stale { confirm(aliceBatch) }
        stale { confirm(next, setOf(next.items.single().id, "not-a-candidate")) }
        val skipped = preview()
        assertEquals(WatchedResult(0, 1), confirm(skipped, emptySet()))
        stale { confirm(skipped) }
        assertTrue(writes.isEmpty())
    }

    @Test
    fun newRemoteResumePointOrLocalChangeInvalidatesSelection() = withLibrary {
        val id = link()
        library.movies.setSeenWithoutHistory(id, true)
        val beforePlayback = preview()
        remote = remote.copy(positionTicks = 1)
        assertEquals(WatchedResult(0, 1), confirm(beforePlayback))
        remote = remote.copy(positionTicks = 0)
        val beforeEdit = preview()
        library.movies.setSeenWithoutHistory(id, false)
        assertEquals(WatchedResult(0, 1), confirm(beforeEdit))
        assertFalse(library.movies.entries.first().single().watched)
        assertTrue(writes.isEmpty())
    }

    @Test
    fun unavailableWritesAreSkippedAndRequireFreshConsent() = withLibrary {
        library.movies.setSeenWithoutHistory(link(), true)
        for (reason in listOf(ServerError.UNSUPPORTED, ServerError.FORBIDDEN)) {
            val batch = preview()
            blocked = reason
            assertEquals(WatchedResult(0, 1), confirm(batch))
            blocked = null
            stale { confirm(batch) }
        }
        assertTrue(writes.isEmpty())
        assertTrue(library.movies.entries.first().single().watched)
    }

    @Test
    fun ambiguousServerAcknowledgementRequiresNewConsent() = withLibrary {
        library.movies.setSeenWithoutHistory(link(), true)
        val batch = preview()
        blocked = ServerError.STALE
        stale { confirm(batch) }
        assertEquals(SyncOutcome.FAILED, manager.status(profile).history.first().outcome)
        blocked = null
        stale { confirm(batch) }
        scan()
        assertTrue(writes.isEmpty())
    }

    @Test
    fun uncertainWriteIsNeitherReportedAsSkippedNorRetriedByAScan() = withLibrary {
        library.movies.setSeenWithoutHistory(link(), true)
        val batch = preview()
        acknowledge = false
        stale { confirm(batch) }
        val report = manager.status(profile).history.first()
        assertEquals(SyncOutcome.FAILED, report.outcome)
        assertEquals(0, report.watched)
        stale { confirm(batch) }
        scan()
        assertEquals(listOf("film"), writes)
    }

    @Test
    fun moviePullSetsOnlyAStatusAndPreservesLocalResumePosition() = withLibrary {
        val movieId = link()
        library.movies.setPosition(movieId, 1234)
        remote = remote.copy(played = true)
        scan()
        val batch = preview()
        assertEquals(SyncDirection.PULL, batch.items.single().direction)
        assertFalse(library.movies.entries.first().single().watched)
        assertEquals(WatchedResult(1, 0), confirm(batch))
        assertTrue(preview().items.isEmpty())
        val movie = library.movies.entries.first().single()
        assertTrue(movie.seenWithoutHistory)
        assertTrue(movie.watches.isEmpty())
        assertEquals(1234L, movie.positionTicks)
        assertTrue(writes.isEmpty())
    }

    @Test
    fun pagedEpisodesApplyOnlySelectedRowsWithoutMarkingSeriesOrCreatingHistory() = withLibrary {
        val seriesId = link(show = true)
        library.series.recordEpisode(seriesId, 1, 1, WatchDraft(null, "First viewing"))
        library.series.saveProgress(seriesId, 1, 2, 9)
        rows = listOf(rows.first(), rows.last().copy(played = true))
        val original = library.series.entries.first().single()
        scan()
        val batch = preview()
        assertEquals(2, batch.items.size)
        assertEquals(2, batch.items.map { it.id }.distinct().size)
        assertTrue(pages.containsAll(listOf(0, 1)))
        assertTrue(writes.isEmpty())
        assertEquals(original, library.series.entries.first().single())
        val push = batch.items.single { it.direction == SyncDirection.PUSH }
        assertEquals(WatchedResult(1, 1), confirm(batch, setOf(push.id)))
        assertEquals(original, library.series.entries.first().single())
        val remaining = preview()
        assertEquals(SyncDirection.PULL, remaining.items.single().direction)
        assertEquals(WatchedResult(1, 0), confirm(remaining))
        assertTrue(preview().items.isEmpty())
        assertEquals(listOf("first"), writes)
        val episodes = library.series.entries.first().single().seasons.single().episodes
        assertEquals(original.seasons.single().episodes.single { it.number == 1 }, episodes.single { it.number == 1 })
        val second = episodes.single { it.number == 2 }
        assertTrue(second.seenWithoutHistory)
        assertTrue(second.watches.isEmpty())
        assertEquals(9, second.progressMinutes)
    }

    @Test
    fun oneStaleEpisodeDoesNotInvalidateTheOtherSelectedRow() = withLibrary {
        val seriesId = link(show = true)
        library.series.recordEpisode(seriesId, 1, 1, WatchDraft(null))
        rows = listOf(rows.first(), rows.last().copy(played = true))
        val batch = preview()
        assertEquals(2, batch.items.size)
        rows = listOf(rows.first().copy(positionTicks = 1), rows.last())
        assertEquals(WatchedResult(1, 1), confirm(batch))
        assertTrue(writes.isEmpty())
        assertEquals(2, library.series.entries.first().single().watchedCount)
    }

    @Test
    fun unlinkedEpisodeAndInProgressRemoteEpisodeCannotBeMarked() = withLibrary {
        val seriesId = link(show = true)
        for (episode in 1..3) library.series.recordEpisode(seriesId, 1, episode, WatchDraft(null))
        rows = listOf(
            rows.first().copy(positionTicks = 1),
            rows.last().copy(positionTicks = null),
            RemoteEpisode("third", 1, 3, "Local number matches but never imported", false, 0),
        )
        val original = library.series.entries.first()
        assertTrue(preview().items.isEmpty())
        assertTrue(writes.isEmpty())
        assertEquals(original, library.series.entries.first())
    }

    @Test
    fun changedEpisodeIdOrNumberCannotRedirectAnImportedLink() = withLibrary {
        val seriesId = link(show = true)
        library.series.recordEpisode(seriesId, 1, 1, WatchDraft(null))
        val original = library.series.entries.first()
        rows = listOf(rows.first().copy(id = "replacement"), rows.last().copy(number = 3, played = true))
        assertTrue(preview().items.isEmpty())
        assertTrue(pages.isNotEmpty())
        assertTrue(writes.isEmpty())
        assertEquals(original, library.series.entries.first())
    }

    @Test
    fun exclusionsDoNotAuthorizeChangesOrTreatPartialEpisodeListsAsDeletions() = withLibrary {
        val seriesId = link(show = true)
        val original = rows
        rows = listOf(rows.first().copy(title = "Replaced"))
        val partial = preview()
        assertTrue(partial.items.isEmpty())
        assertEquals(mapOf(WatchedExclusion.CHANGED to 1, WatchedExclusion.UNMATCHED to 1), partial.excluded)
        library.series.recordEpisode(seriesId, 1, 1, WatchDraft(null))
        rows = listOf(original.first().copy(positionTicks = 100), original.last().copy(played = null))
        assertEquals(mapOf(WatchedExclusion.IN_PROGRESS to 1, WatchedExclusion.UNKNOWN to 1), preview().excluded)
        for ((reason, category) in listOf(
            ServerError.UNSUPPORTED to WatchedExclusion.UNSUPPORTED,
            ServerError.FORBIDDEN to WatchedExclusion.DENIED,
            ServerError.ITEM_UNAVAILABLE to WatchedExclusion.UNAVAILABLE,
        )) {
            readError = reason
            assertEquals(mapOf(category to 2), preview().excluded)
        }
        readError = null
        rows = original
        assertEquals(1, preview().items.size)
        assertEquals(2, library.servers.watchedLinks(manager.bindings(profile).single()).size)
        assertTrue(writes.isEmpty())
    }

    @Test
    fun interruptedBatchOnlyCountsCompletedChangesAndRequiresFreshConfirmation() = withLibrary {
        val id = link(show = true)
        library.series.recordEpisode(id, 1, 2, WatchDraft(null))
        rows = listOf(rows.first().copy(played = true), rows.last())
        val pending = preview()
        assertEquals(listOf(SyncDirection.PULL, SyncDirection.PUSH), pending.items.map { it.direction })
        blocked = ServerError.OFFLINE
        assertEquals(ServerError.OFFLINE, assertFailsWith<ServerFailure> { confirm(pending) }.reason)
        assertEquals(1, pending.verifiedCount)
        assertEquals(1, manager.status(profile).history.first().watched)
        blocked = null
        stale { confirm(pending) }
        val fresh = preview()
        assertEquals(0, fresh.verifiedCount)
        assertEquals(SyncDirection.PUSH, fresh.items.single().direction)
        assertTrue(writes.isEmpty())
    }
}
