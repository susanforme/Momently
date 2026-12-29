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
            return remote
        }

        override suspend fun episodes(session: ServerSession, seriesId: String, offset: Int): EpisodePage {
            assertEquals("show", seriesId)
            pages += offset
            return EpisodePage(listOf(rows[offset]), (offset + 1).takeIf { it < rows.size }, rows.size)
        }

        override suspend fun markPlayed(session: ServerSession, remoteId: String) {
            assertEquals(profile, session.profile)
            writes += remoteId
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

        suspend fun enable() {
            manager.configure(profile, SyncOptions(syncWatched = true))
            assertTrue(manager.status(profile).options.syncWatched)
        }

        suspend fun sync(expected: Int) {
            val report = manager.runSync(profile)
            assertEquals(SyncOutcome.SUCCESS, report.outcome)
            assertEquals(expected, report.watched)
            assertEquals(0, report.conflicts)
            assertEquals(0L, manager.status(profile).unresolved)
        }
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
    fun moviePushRequiresConsentAndKnownZeroPositionAndNeverReplays() = withLibrary {
        val movieId = link()
        library.movies.addWatch(movieId, WatchDraft(null, "Local viewing"))
        val original = library.movies.entries.first().single()
        assertFalse(manager.status(profile).options.syncWatched)
        sync(0)
        enable()
        for (ticks in listOf(600_000_000L, null)) {
            remote = remote.copy(positionTicks = ticks)
            sync(0)
        }
        assertTrue(writes.isEmpty())
        assertEquals(original, library.movies.entries.first().single())
        remote = remote.copy(positionTicks = 0)
        sync(1)
        assertEquals(1, manager.status(profile).history.first().watched)
        sync(0)
        assertEquals(listOf("film"), writes)
        assertEquals(original, library.movies.entries.first().single())
    }

    @Test
    fun anotherUserOnTheSameServerDoesNotInheritWatchedConsent() = withLibrary {
        link()
        enable()
        val bob = manager.login(ServerKind.JELLYFIN, "Home", "https://media.invalid", "Bob", "synthetic")
        library.servers.apply(bob.id, "view", listOf(ImportChoice(remote, null)))
        val bobMovie = library.servers.bindings(bob.id).single().ref.id
        library.movies.setSeenWithoutHistory(bobMovie, true)
        assertFalse(manager.status(bob).options.syncWatched)
        val report = manager.runSync(bob)
        assertEquals(SyncOutcome.SUCCESS, report.outcome)
        assertEquals(0, report.watched)
        assertTrue(writes.isEmpty())
    }

    @Test
    fun moviePullSetsOnlyAStatusAndPreservesLocalResumePosition() = withLibrary {
        val movieId = link()
        library.movies.setPosition(movieId, 1234)
        remote = remote.copy(played = true)
        sync(0)
        assertFalse(library.movies.entries.first().single().watched)
        enable()
        sync(1)
        sync(0)
        val movie = library.movies.entries.first().single()
        assertTrue(movie.seenWithoutHistory)
        assertTrue(movie.watches.isEmpty())
        assertEquals(1234L, movie.positionTicks)
        assertTrue(writes.isEmpty())
    }

    @Test
    fun importedEpisodesSyncBothWaysAcrossPagesWithoutChangingSeriesOrHistory() = withLibrary {
        val seriesId = link(show = true)
        library.series.recordEpisode(seriesId, 1, 1, WatchDraft(null, "First viewing"))
        library.series.saveProgress(seriesId, 1, 2, 9)
        rows = listOf(rows.first(), rows.last().copy(played = true))
        val first = library.series.entries.first().single().seasons.single().episodes.single { it.number == 1 }
        enable()
        sync(2)
        sync(0)
        assertTrue(pages.containsAll(listOf(0, 1)))
        assertEquals(listOf("first"), writes)
        val episodes = library.series.entries.first().single().seasons.single().episodes
        assertEquals(first, episodes.single { it.number == 1 })
        val second = episodes.single { it.number == 2 }
        assertTrue(second.seenWithoutHistory)
        assertTrue(second.watches.isEmpty())
        assertEquals(9, second.progressMinutes)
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
        enable()
        sync(0)
        assertTrue(writes.isEmpty())
        assertEquals(original, library.series.entries.first())
    }

    @Test
    fun changedEpisodeIdOrNumberCannotRedirectAnImportedLink() = withLibrary {
        val seriesId = link(show = true)
        library.series.recordEpisode(seriesId, 1, 1, WatchDraft(null))
        val original = library.series.entries.first()
        rows = listOf(rows.first().copy(id = "replacement"), rows.last().copy(number = 3, played = true))
        enable()
        val result = manager.runSync(profile)
        assertTrue(pages.isNotEmpty())
        assertEquals(0, result.watched)
        assertTrue(writes.isEmpty())
        assertEquals(original, library.series.entries.first())
    }
}
