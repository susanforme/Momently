package app.momently.data

import app.momently.data.servers.ManagedServers
import app.momently.data.servers.ServerApi
import app.momently.data.servers.ServerSession
import app.momently.media.*
import app.momently.media.SyncDirection.PULL
import app.momently.media.SyncDirection.PUSH
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

class ManagedServersTest {
    private class FakeApi(val kind: ServerKind) : ServerApi {
        val libraries = listOf(ServerView("one", "Films"), ServerView("two", "Mixed"))
        var remote = RemoteItem("42", MediaKind.MOVIE, "Example", 2024, favorite = false, played = false, positionTicks = 0)
        var catalog: List<RemoteItem> = emptyList()
        val offsets = mutableListOf<Int>()
        var episodePage = EpisodePage(emptyList(), null)
        val episodeOffsets = mutableListOf<Int>()
        var serverId = "server"
        var expiredId: String? = null
        var offlineLogout = false
        var loseReadBack = false
        var itemError: ServerError? = null
        var ignoreWrite = false
        var logins = 0
        val logouts = mutableListOf<String>()
        val favoriteWrites = mutableListOf<Pair<String, Boolean>>()
        val playedWrites = mutableListOf<String>()
        var posterReads = 0
        var posterLifetime = 60_000L
        override suspend fun poster(session: ServerSession, remoteId: String): DownloadedImage {
            assertEquals(remote.id, remoteId)
            posterReads++
            if (expiredId == session.profile.id) throw ServerFailure(ServerError.AUTH)
            val output = java.io.ByteArrayOutputStream()
            javax.imageio.ImageIO.write(java.awt.image.BufferedImage(12, 18, 1), "png", output)
            return DownloadedImage(output.toByteArray(), artworkNow() + posterLifetime)
        }

        val fieldWrites = mutableListOf<Pair<PlaybackField, Long>>()

        override suspend fun updateField(session: ServerSession, id: String, field: PlaybackField, value: Long) {
            assertEquals(ServerKind.JELLYFIN, kind)
            fieldWrites += field to value
            if (ignoreWrite) return
            if (id != remote.id) {
                assertEquals(PlaybackField.POSITION, field)
                episodePage = episodePage.copy(items = episodePage.items.map {
                    if (it.id == id) it.copy(positionTicks = value) else it
                })
                return
            }
            remote = when (field) {
                PlaybackField.POSITION -> remote.copy(positionTicks = value)
                PlaybackField.RATING -> remote.copy(rating = value.toInt())
                PlaybackField.PLAYED -> error("Use the dedicated endpoint")
            }
        }

        override suspend fun authenticate(
            id: String, name: String, baseUrl: String, username: String, password: String,
        ): ServerSession {
            logins++
            return ServerSession(ServerProfile(id, kind, name, baseUrl, serverId, username, username), "token-$id")
        }

        override suspend fun restore(profile: ServerProfile, token: String): ServerSession {
            if (expiredId == profile.id) throw ServerFailure(ServerError.AUTH)
            return ServerSession(profile.copy(serverId = serverId), token)
        }

        override suspend fun logout(session: ServerSession) {
            logouts += session.profile.id
            if (offlineLogout) throw ServerFailure(ServerError.OFFLINE)
        }

        override suspend fun views(session: ServerSession): List<ServerView> {
            if (session.profile.id == expiredId) throw ServerFailure(ServerError.AUTH)
            return libraries
        }

        override suspend fun items(session: ServerSession, viewId: String, offset: Int): ServerPage {
            offsets += offset
            if (catalog.isEmpty()) return ServerPage(listOf(remote), null)
            val page = catalog.drop(offset).take(2)
            return ServerPage(page, (offset + page.size).takeIf { it < catalog.size }, catalog.size)
        }

        override suspend fun episodes(session: ServerSession, seriesId: String, offset: Int): EpisodePage {
            assertEquals(remote.id, seriesId)
            assertEquals(MediaKind.SERIES, remote.kind)
            episodeOffsets += offset
            return episodePage
        }

        override suspend fun item(session: ServerSession, remoteId: String): RemoteItem {
            assertEquals(remote.id, remoteId)
            itemError?.let { throw ServerFailure(it) }
            if (loseReadBack && favoriteWrites.isNotEmpty()) throw ServerFailure(ServerError.OFFLINE)
            return remote
        }

        override suspend fun favorite(session: ServerSession, remoteId: String, value: Boolean) {
            assertEquals(remote.id, remoteId)
            favoriteWrites += session.profile.id to value
            if (!ignoreWrite) remote = remote.copy(favorite = value)
        }

        override suspend fun markPlayed(session: ServerSession, remoteId: String) {
            assertEquals(remote.id, remoteId)
            playedWrites += session.profile.id
            if (!ignoreWrite) remote = remote.copy(played = true)
        }
    }

    private class Fixture(val path: Path) {
        val jelly = FakeApi(ServerKind.JELLYFIN)
        val emby = FakeApi(ServerKind.EMBY)
        var library = openMediaLibrary(path)
        private fun open() = ManagedServers(library.servers, { if (it == ServerKind.EMBY) emby else jelly })
        var manager = open()

        fun close() {
            manager.close()
            library.close()
        }

        fun restart() {
            close()
            library = openMediaLibrary(path)
            manager = open()
        }

        suspend fun login(user: String = "Alice", api: FakeApi = jelly) =
            manager.login(api.kind, "Home", "https://media.test/", user, "synthetic")

        suspend fun link(api: FakeApi = jelly): ServerProfile {
            val profile = login(api = api)
            val view = manager.views(profile).first()
            val row = manager.preview(profile, view, 0).rows.single()
            manager.importItems(profile, view, listOf(ImportChoice(row.item, null, row)))
            return profile
        }

        suspend fun binding(profile: ServerProfile) = manager.bindings(profile).single()
        suspend fun review(profile: ServerProfile) = manager.compare(profile, binding(profile))

        suspend fun resumeAfterFirstPage(): Pair<ServerProfile, ServerView> {
            jelly.catalog = (1..3).map { jelly.remote.copy(id = "movie$it", title = "Film $it") }
            val profile = login()
            val view = manager.views(profile).first()
            val page = manager.preview(profile, view, 0)
            assertEquals(2, page.nextOffset)
            assertEquals(3, page.total)
            assertNull(manager.views(profile).first().resumeOffset)
            val confirmed = manager.preview(profile, view, 0).rows.map { ImportChoice(it.item, null, it) }
            assertEquals(2, manager.importItems(profile, view, confirmed).created)
            restart()
            manager.reconnect(profile, "synthetic")
            val (resumed, other) = manager.views(profile)
            assertEquals(2, resumed.resumeOffset)
            assertNull(other.resumeOffset)
            jelly.offsets.clear()
            return profile to resumed
        }
    }

    private fun withLibrary(block: suspend Fixture.() -> Unit) = runBlocking {
        val directory = Files.createTempDirectory("momently-managed")
        try {
            val fixture = Fixture(directory.resolve("library.db"))
            try {
                fixture.block()
            } finally {
                fixture.close()
            }
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    private suspend fun rejected(reason: ServerError, block: suspend () -> Unit) {
        assertEquals(reason, assertFailsWith<ServerFailure> { block() }.reason)
    }

    private suspend fun Fixture.missing(profile: ServerProfile): UnavailableLink {
        val failure = assertFailsWith<ServerFailure> { review(profile) }
        assertEquals(ServerError.ITEM_UNAVAILABLE, failure.reason)
        return assertNotNull(failure.unavailable)
    }

    @Test
    fun aRoutineCheckOnlyFlagsAnUnavailableLinkAndDoesNotMistakeNetworkFailuresForMissingItems() = withLibrary {
        val profile = link()
        val before = binding(profile)
        val movies = library.movies.entries.first()
        for ((reason, outcome) in listOf(ServerError.FORBIDDEN to SyncOutcome.FAILED, ServerError.OFFLINE to SyncOutcome.RETRY)) {
            jelly.itemError = reason
            val report = manager.runSync(profile)
            assertEquals(outcome, report.outcome)
            assertEquals(0, report.conflicts)
            assertEquals(before, binding(profile))
        }
        jelly.itemError = ServerError.ITEM_UNAVAILABLE
        val report = manager.runSync(profile)
        assertEquals(SyncOutcome.SUCCESS, report.outcome)
        assertEquals(1, report.conflicts)
        assertEquals(before.copy(conflict = true), binding(profile))
        rejected(ServerError.STALE) { manager.unlinkUnavailable(profile, UnavailableLink(binding(profile))) }
        assertEquals(movies, library.movies.entries.first())
        assertTrue(jelly.favoriteWrites.isEmpty() && jelly.playedWrites.isEmpty() && jelly.fieldWrites.isEmpty())
    }

    @Test
    fun unlinkingAnUnavailableItemRequiresFreshEvidenceAndNeverDeletesTheMovie() = withLibrary {
        val profile = link()
        val other = login("Bob")
        val before = binding(profile)
        val movies = library.movies.entries.first()
        for (reason in listOf(ServerError.FORBIDDEN, ServerError.OFFLINE, ServerError.STALE, ServerError.RESPONSE)) {
            jelly.itemError = reason
            val failure = assertFailsWith<ServerFailure> { review(profile) }
            assertEquals(reason, failure.reason)
            assertNull(failure.unavailable)
            jelly.itemError = ServerError.ITEM_UNAVAILABLE
            val pending = missing(profile)
            jelly.itemError = reason
            rejected(reason) { manager.unlinkUnavailable(profile, pending) }
            rejected(ServerError.STALE) { manager.unlinkUnavailable(profile, pending) }
            assertEquals(before, binding(profile))
        }
        jelly.itemError = ServerError.ITEM_UNAVAILABLE
        val recovered = missing(profile)
        jelly.itemError = null
        rejected(ServerError.STALE) { manager.unlinkUnavailable(profile, recovered) }
        jelly.itemError = ServerError.ITEM_UNAVAILABLE
        val discarded = missing(profile)
        manager.discardUnavailable(profile, discarded)
        rejected(ServerError.STALE) { manager.unlinkUnavailable(profile, discarded) }
        val obsolete = missing(profile)
        val confirmed = missing(profile)
        rejected(ServerError.STALE) { manager.unlinkUnavailable(profile, obsolete) }
        rejected(ServerError.STALE) { manager.unlinkUnavailable(other, confirmed) }
        rejected(ServerError.STALE) { manager.unlinkUnavailable(profile, UnavailableLink(before)) }
        assertEquals(before, binding(profile))
        manager.unlinkUnavailable(profile, confirmed)
        rejected(ServerError.STALE) { manager.unlinkUnavailable(profile, confirmed) }
        assertTrue(manager.bindings(profile).isEmpty())
        assertEquals(movies, library.movies.entries.first())
        assertTrue(jelly.favoriteWrites.isEmpty() && jelly.playedWrites.isEmpty() && jelly.fieldWrites.isEmpty())
    }

    @Test
    fun lostLoginOrChangedLocalSnapshotProtectsTheLinkWhileManualOfflineUnlinkStillWorks() = withLibrary {
        val profile = link(emby)
        emby.itemError = ServerError.ITEM_UNAVAILABLE
        val first = missing(profile)
        emby.expiredId = profile.id
        rejected(ServerError.AUTH) { manager.unlinkUnavailable(profile, first) }
        assertFalse(profile.id in manager.connected.first())
        emby.expiredId = null
        manager.reconnect(profile, "synthetic")
        rejected(ServerError.STALE) { manager.unlinkUnavailable(profile, first) }
        val pending = missing(profile)
        library.movies.setFavorite(pending.binding.ref.id, true)
        rejected(ServerError.STALE) { manager.unlinkUnavailable(profile, pending) }
        assertTrue(binding(profile).localFavorite)
        manager.signOut(profile)
        manager.unlink(profile, binding(profile))
        assertTrue(manager.bindings(profile).isEmpty())
        assertTrue(library.movies.entries.first().single().favorite)
    }

    @Test
    fun disconnectsOnlyTheExpiredAccountAndRevalidatesIdentityOnReconnect() = withLibrary {
        val alice = login()
        val bob = login("Bob")
        val other = login(api = emby)
        rejected(ServerError.DUPLICATE) { login("ALICE") }
        assertEquals(2, jelly.logins)
        rejected(ServerError.ACCOUNT) { manager.views(alice.copy(userId = bob.userId)) }
        jelly.expiredId = alice.id
        rejected(ServerError.AUTH) { manager.views(alice) }
        assertEquals(setOf(bob.id, other.id), manager.connected.first())
        assertEquals(jelly.libraries, manager.views(bob))
        jelly.serverId = "replacement"
        rejected(ServerError.ACCOUNT) { manager.reconnect(alice, "synthetic") }
        assertEquals(listOf(alice.id), jelly.logouts)
        jelly.serverId = alice.serverId
        jelly.expiredId = null
        manager.reconnect(alice, "synthetic")
        assertEquals(jelly.libraries, manager.views(alice))
        jelly.offlineLogout = true
        manager.signOut(bob)
        manager.remove(alice)
        assertEquals(setOf(other.id), manager.connected.first())
        assertEquals(listOf(alice.id, bob.id, alice.id), jelly.logouts)
        restart()
        assertEquals(setOf(other, bob), manager.profiles.first().toSet())
        assertTrue(manager.connected.first().isEmpty())
        rejected(ServerError.AUTH) { manager.views(other) }
        rejected(ServerError.ACCOUNT) { manager.reconnect(alice, "synthetic") }
    }

    @Test
    fun previewIsScopedToOneAccountViewAndUnmodifiedRowAndConsumedOnImport() = withLibrary {
        val a = login()
        val b = login("Bob")
        val (view, other) = manager.views(a)
        val row = manager.preview(a, view, 0).rows.single()
        val choice = ImportChoice(row.item, null, row)
        suspend fun apply(profile: ServerProfile, source: ServerView, candidate: ImportChoice) =
            manager.importItems(profile, source, listOf(candidate))
        rejected(ServerError.STALE) { apply(b, view, choice) }
        rejected(ServerError.STALE) { apply(a, other, choice) }
        rejected(ServerError.STALE) { apply(a, view, choice.copy(item = row.item.copy(title = "Changed"))) }
        rejected(ServerError.STALE) { apply(a, view, choice.copy(expected = null)) }
        rejected(ServerError.STALE) { apply(a, view, choice.copy(localId = "missing")) }
        assertTrue(library.movies.entries.first().isEmpty())
        assertEquals(ImportResult(1, 0, 0), apply(a, view, choice))
        rejected(ServerError.STALE) { apply(a, view, choice) }
        assertEquals(1, library.movies.entries.first().size)
        val linked = binding(a)
        rejected(ServerError.STALE) { manager.compare(b, linked) }
        rejected(ServerError.STALE) { manager.unlink(b, linked) }
        val previous = review(a)
        manager.unlink(a, linked)
        rejected(ServerError.STALE) { manager.syncFavorite(a, previous, PUSH) }
        assertTrue(manager.bindings(a).isEmpty())
        assertEquals(1, library.movies.entries.first().size)
    }

    @Test
    fun replacedServerItemInvalidatesImportAndRequiresANewPreview() = withLibrary {
        val profile = login()
        val view = manager.views(profile).first()
        val row = manager.preview(profile, view, 0).rows.single()
        val choices = listOf(ImportChoice(row.item, null, row))
        jelly.remote = jelly.remote.copy(externalIds = mapOf("tmdb" to "42"))
        rejected(ServerError.STALE) { manager.importItems(profile, view, choices) }
        jelly.remote = row.item
        rejected(ServerError.STALE) { manager.importItems(profile, view, choices) }
        assertTrue(manager.bindings(profile).isEmpty())
        assertTrue(library.movies.entries.first().isEmpty())
    }

    @Test
    fun resumesConfirmedPageAfterRestartAndClearsCheckpointAfterLastImport() = withLibrary {
        val (profile, view) = resumeAfterFirstPage()
        val page = manager.preview(profile, view, checkNotNull(view.resumeOffset))
        assertEquals(listOf(1, 2), jelly.offsets)
        assertNull(page.nextOffset)
        assertEquals(3, page.total)
        val row = page.rows.single()
        assertEquals("movie3", row.item.id)
        assertEquals(1, manager.importItems(profile, view, listOf(ImportChoice(row.item, null, row))).created)
        restart()
        manager.reconnect(profile, "synthetic")
        assertNull(manager.views(profile).first().resumeOffset)
        assertEquals(setOf("movie1", "movie2", "movie3"), manager.bindings(profile).map { it.remoteId }.toSet())
    }

    @Test
    fun explicitlyFinishesASkippedLastPageWithoutChangingRecords() = withLibrary {
        val (profile, view) = resumeAfterFirstPage()
        manager.preview(profile, view, 0)
        rejected(ServerError.STALE) { manager.importItems(profile, view, emptyList()) }
        manager.preview(profile, view, checkNotNull(view.resumeOffset))
        assertEquals(ImportResult(0, 0, 0), manager.importItems(profile, view, emptyList()))
        assertNull(manager.views(profile).first().resumeOffset)
        assertEquals(2, library.movies.entries.first().size)
    }

    @Test
    fun changedPageBoundaryBlocksResumeButAllowsStartingOver() = withLibrary {
        val (profile, view) = resumeAfterFirstPage()
        jelly.catalog = jelly.catalog.toMutableList().apply { this[1] = this[1].copy(id = "replacement") }
        rejected(ServerError.STALE) { manager.preview(profile, view, checkNotNull(view.resumeOffset)) }
        assertEquals(listOf(1), jelly.offsets)
        assertEquals(2, manager.bindings(profile).size)
        val fresh = manager.preview(profile, manager.views(profile).first(), 0)
        assertEquals(listOf("movie1", "replacement"), fresh.rows.map { it.item.id })
        assertEquals(0, jelly.offsets.last())
    }

    @Test
    fun favoritePullAndUnchangedPushAvoidWritesAndConfirmedPushSurvivesRestart() = withLibrary {
        jelly.remote = jelly.remote.copy(favorite = true)
        val profile = link()
        val movieId = binding(profile).ref.id
        manager.syncFavorite(profile, review(profile), PULL)
        assertTrue(library.movies.entries.first().single().favorite)
        manager.syncFavorite(profile, review(profile), PUSH)
        assertTrue(jelly.favoriteWrites.isEmpty())
        library.movies.setFavorite(movieId, false)
        val confirmation = review(profile)
        rejected(ServerError.STALE) { manager.syncFavorite(profile, confirmation.copy(), PUSH) }
        manager.syncFavorite(profile, confirmation, PUSH)
        rejected(ServerError.STALE) { manager.syncFavorite(profile, confirmation, PUSH) }
        assertEquals(listOf(profile.id to false), jelly.favoriteWrites)
        restart()
        assertEquals(false, binding(profile).remoteFavorite)
        assertFalse(binding(profile).localFavorite)
    }

    @Test
    fun localAndRemoteConflictsInvalidateConsentBeforeAnyWrite() = withLibrary {
        val profile = link()
        val baseline = review(profile)
        library.movies.setFavorite(baseline.binding.ref.id, true)
        rejected(ServerError.STALE) { manager.syncFavorite(profile, baseline, PUSH) }
        val pending = review(profile)
        jelly.remote = jelly.remote.copy(favorite = true)
        rejected(ServerError.STALE) { manager.syncFavorite(profile, pending, PUSH) }
        jelly.remote = jelly.remote.copy(favorite = false)
        rejected(ServerError.STALE) { manager.syncFavorite(profile, pending, PUSH) }
        jelly.remote = jelly.remote.copy(title = "Different movie")
        rejected(ServerError.STALE) { review(profile) }
        assertTrue(jelly.favoriteWrites.isEmpty())
        assertEquals(false, binding(profile).remoteFavorite)
    }

    @Test
    fun failedFavoriteReadBackNeedsFreshComparisonAndNeverReplaysBlindly() = withLibrary {
        val profile = link()
        library.movies.setFavorite(binding(profile).ref.id, true)
        val pending = review(profile)
        jelly.loseReadBack = true
        rejected(ServerError.OFFLINE) { manager.syncFavorite(profile, pending, PUSH) }
        assertEquals(true, jelly.remote.favorite)
        assertEquals(false, binding(profile).remoteFavorite)
        jelly.loseReadBack = false
        rejected(ServerError.STALE) { manager.syncFavorite(profile, pending, PUSH) }
        manager.syncFavorite(profile, review(profile), PUSH)
        assertEquals(listOf(profile.id to true), jelly.favoriteWrites)
        assertEquals(true, binding(profile).remoteFavorite)
    }

    @Test
    fun playedPushRequiresZeroProgressUnchangedReviewAndPositiveReadBack() = withLibrary {
        val profile = link()
        library.movies.addWatch(binding(profile).ref.id, WatchDraft(null, "Personal note"))
        val movie = library.movies.entries.first().single()
        for (ticks in listOf(null, 500L)) {
            jelly.remote = jelly.remote.copy(positionTicks = ticks)
            rejected(ServerError.UNSUPPORTED) { manager.syncPlayed(profile, review(profile), PUSH) }
        }
        jelly.remote = jelly.remote.copy(positionTicks = 0L)
        val pending = review(profile)
        jelly.remote = jelly.remote.copy(positionTicks = 50L)
        rejected(ServerError.STALE) { manager.syncPlayed(profile, pending, PUSH) }
        assertTrue(jelly.playedWrites.isEmpty())
        jelly.remote = jelly.remote.copy(positionTicks = 0L)
        jelly.ignoreWrite = true
        val ignored = review(profile)
        rejected(ServerError.STALE) { manager.syncPlayed(profile, ignored, PUSH) }
        assertEquals(false, binding(profile).played)
        jelly.ignoreWrite = false
        rejected(ServerError.STALE) { manager.syncPlayed(profile, ignored, PUSH) }
        assertEquals(listOf(profile.id), jelly.playedWrites)
        val approved = review(profile)
        manager.syncPlayed(profile, approved, PUSH)
        rejected(ServerError.STALE) { manager.syncPlayed(profile, approved, PUSH) }
        assertEquals(listOf(profile.id, profile.id), jelly.playedWrites)
        assertEquals(true, binding(profile).played)
        assertEquals(movie, library.movies.entries.first().single())
    }

    @Test
    fun adoptingPlayedDoesNotCreateViewingsAndEmbyPushNeedsExplicitReview() = withLibrary {
        val profile = link(emby)
        emby.remote = emby.remote.copy(played = true)
        manager.syncPlayed(profile, review(profile), PULL)
        val movie = library.movies.entries.first().single()
        assertTrue(movie.seenWithoutHistory)
        assertTrue(movie.watches.isEmpty())
        emby.remote = emby.remote.copy(played = false)
        assertTrue(emby.playedWrites.isEmpty())
        manager.syncPlayed(profile, review(profile), PUSH)
        assertEquals(listOf(profile.id), emby.playedWrites)
        assertEquals(movie, library.movies.entries.first().single())
    }

    @Test
    fun seriesPlayedIsUnsupportedInBothDirections() = withLibrary {
        jelly.remote = jelly.remote.copy(kind = MediaKind.SERIES)
        val profile = link()
        rejected(ServerError.UNSUPPORTED) { manager.syncPlayed(profile, review(profile), PUSH) }
        jelly.remote = jelly.remote.copy(played = true)
        rejected(ServerError.UNSUPPORTED) { manager.syncPlayed(profile, review(profile), PULL) }
        assertTrue(jelly.playedWrites.isEmpty())
        assertNull(binding(profile).localPlayed)
    }

    private val pilot = RemoteEpisode("e1", 1, 1, "Pilot", true, 1_200_000_000)
    private val second = RemoteEpisode("e2", 1, 2, "Second", false, 600_000_000)

    @Test
    fun episodeConsentIsConsumedWhenSelectedRemoteDataChangesAndOnlyChosenRowsAreRetested() = withLibrary {
        jelly.remote = jelly.remote.copy(kind = MediaKind.SERIES)
        val profile = link()
        val show = binding(profile)
        val page = EpisodePage(listOf(pilot, second), null)
        jelly.episodePage = page
        val stale = manager.episodes(profile, show, 40)
        jelly.episodePage = page.copy(items = listOf(pilot.copy(positionTicks = 0), second))
        rejected(ServerError.STALE) { manager.importEpisodes(profile, stale, setOf(pilot.id)) }
        assertTrue(library.series.entries.first().single().seasons.isEmpty())
        jelly.episodePage = page
        rejected(ServerError.STALE) { manager.importEpisodes(profile, stale, setOf(pilot.id)) }

        val current = manager.episodes(profile, show, 40)
        jelly.episodePage = page.copy(items = listOf(pilot, second.copy(played = true)))
        assertEquals(1, manager.importEpisodes(profile, current, setOf(pilot.id)))
        rejected(ServerError.STALE) { manager.importEpisodes(profile, current, setOf(second.id)) }
        assertEquals(listOf(40, 40, 40, 40), jelly.episodeOffsets)
        assertEquals(listOf(LocalEpisode(1, 1, true, 2)), library.servers.episodeStates(show))
    }

    @Test
    fun episodeReviewCannotBeTransferredToAnotherAccountOrShow() = withLibrary {
        jelly.remote = jelly.remote.copy(kind = MediaKind.SERIES)
        jelly.episodePage = EpisodePage(listOf(pilot), null)
        val alice = link()
        val bob = login("Bob")
        val show = binding(alice)
        rejected(ServerError.STALE) { manager.episodes(bob, show, 0) }
        val review = manager.episodes(alice, show, 0)
        rejected(ServerError.STALE) { manager.importEpisodes(bob, review, setOf(pilot.id)) }
        val forged = review.copy(binding = show.copy(remoteId = "another"))
        rejected(ServerError.STALE) { manager.importEpisodes(alice, forged, setOf(pilot.id)) }
        jelly.remote = jelly.remote.copy(title = "Replacement show")
        rejected(ServerError.STALE) { manager.importEpisodes(alice, review, setOf(pilot.id)) }
        assertEquals(listOf(0), jelly.episodeOffsets)
        assertTrue(library.series.entries.first().single().seasons.isEmpty())
    }

    @Test
    fun episodeReviewExcludesAllRepeatedIdsAndSeasonNumbers() = withLibrary {
        emby.remote = emby.remote.copy(kind = MediaKind.SERIES)
        emby.episodePage = EpisodePage(
            listOf(pilot, pilot.copy(id = "alternate"), second, second.copy(number = 3), pilot.copy(id = "special", season = 0)),
            nextOffset = 40, total = 55, skipped = 2,
        )
        val profile = link(emby)
        val show = binding(profile)
        val pending = manager.episodes(profile, show, 0)
        assertEquals(6, pending.page.skipped)
        assertEquals(40, pending.page.nextOffset)
        assertEquals("special", pending.page.items.single().id)
        rejected(ServerError.STALE) { manager.importEpisodes(profile, pending, setOf("special", "alternate")) }
        val valid = manager.episodes(profile, show, 0)
        assertEquals(1, manager.importEpisodes(profile, valid, setOf("special")))
        assertEquals(listOf(LocalEpisode(0, 1, true, 2)), library.servers.episodeStates(show))
        assertTrue(emby.playedWrites.isEmpty())
    }

    @Test
    fun episodeImportProtectsHistoryAndProgressCreatedBeforeOrAfterReview() = withLibrary {
        jelly.remote = jelly.remote.copy(kind = MediaKind.SERIES)
        jelly.episodePage = EpisodePage(listOf(pilot, second), null)
        val profile = link()
        val show = binding(profile)
        library.series.recordEpisode(show.ref.id, 1, 1, WatchDraft(null, "Private"))
        library.series.saveProgress(show.ref.id, 1, 1, 24)
        val initial = manager.episodes(profile, show, 0)
        assertEquals(listOf(LocalEpisode(1, 1, true, 24)), initial.existing)
        rejected(ServerError.STALE) { manager.importEpisodes(profile, initial, setOf(pilot.id, second.id)) }
        val fresh = manager.episodes(profile, show, 0)
        library.series.saveProgress(show.ref.id, 1, 2, 15)
        val before = library.series.entries.first()
        rejected(ServerError.STALE) { manager.importEpisodes(profile, fresh, setOf(second.id)) }
        assertEquals(before, library.series.entries.first())
        val episodes = before.single().seasons.single().episodes
        assertEquals("Private", episodes.first().watches.single().note)
        assertEquals(listOf(24, 15), episodes.map { it.progressMinutes })
    }

    @Test
    fun unrepresentableRemoteRatingsCannotBeOverwrittenAsIfEmpty() = withLibrary {
        val profile = link()
        library.movies.setRating(binding(profile).ref.id, 16)
        val empty = review(profile)
        jelly.remote = jelly.remote.copy(ratingUnsupported = true)
        rejected(ServerError.STALE) { manager.syncField(profile, empty, PlaybackField.RATING, PUSH) }
        for (direction in listOf(PUSH, PULL)) {
            val unsupported = review(profile)
            assertTrue(unsupported.ratingUnsupported)
            rejected(ServerError.UNSUPPORTED) { manager.syncField(profile, unsupported, PlaybackField.RATING, direction) }
        }
        assertTrue(jelly.fieldWrites.isEmpty())
        assertEquals(16, binding(profile).localRating)
        jelly.remote = jelly.remote.copy(ratingUnsupported = false)
        manager.syncField(profile, review(profile), PlaybackField.RATING, PUSH)
        assertEquals(listOf(PlaybackField.RATING to 16L), jelly.fieldWrites)
    }

    @Test
    fun playbackConsentExpiresWhenEitherSideChangesOrReadBackFails() = withLibrary {
        val profile = link()
        val id = binding(profile).ref.id
        val position = PlaybackField.POSITION
        val rating = PlaybackField.RATING
        library.movies.setPosition(id, 500L)
        val before = review(profile)
        jelly.remote = jelly.remote.copy(rating = 15)
        rejected(ServerError.STALE) { manager.syncField(profile, before, position, PUSH) }
        val pending = review(profile)
        library.movies.setRating(id, 16)
        rejected(ServerError.STALE) { manager.syncField(profile, pending, rating, PULL) }
        assertTrue(jelly.fieldWrites.isEmpty())
        jelly.ignoreWrite = true
        val ignored = review(profile)
        rejected(ServerError.STALE) { manager.syncField(profile, ignored, position, PUSH) }
        rejected(ServerError.STALE) { manager.syncField(profile, ignored, position, PUSH) }
        assertEquals(0L, binding(profile).positionTicks)
        jelly.ignoreWrite = false
        manager.syncField(profile, review(profile), position, PUSH)
        manager.syncField(profile, review(profile), rating, PULL)
        assertEquals(500L, binding(profile).positionTicks)
        assertEquals(15, binding(profile).localRating)
        assertEquals(listOf(position to 500L, position to 500L), jelly.fieldWrites)
    }

    @Test
    fun importedEpisodeIdentityBlocksRenumberingAndReplacementAcrossPagesAndReconnect() = withLibrary {
        jelly.remote = jelly.remote.copy(kind = MediaKind.SERIES)
        jelly.episodePage = EpisodePage(listOf(pilot), 40)
        val profile = link()
        val show = binding(profile)
        assertEquals(1, manager.importEpisodes(profile, manager.episodes(profile, show, 0), setOf(pilot.id)))
        restart()
        manager.reconnect(profile, "synthetic")
        library.series.saveProgress(show.ref.id, 1, 1, 7)

        val moved = pilot.copy(number = 41)
        val replacement = pilot.copy(id = "replacement", played = false, positionTicks = 0)
        jelly.episodePage = EpisodePage(listOf(moved, replacement, second), null)
        suspend fun fresh() = manager.episodes(profile, show, 40)
        assertEquals(setOf(moved.id, replacement.id), fresh().identityConflicts)
        rejected(ServerError.STALE) { manager.importEpisodes(profile, fresh(), setOf(moved.id, second.id)) }
        assertEquals(listOf(LocalEpisode(1, 1, true, 7)), library.servers.episodeStates(show))
        for (direction in listOf(PULL, PUSH)) {
            rejected(ServerError.STALE) {
                manager.syncEpisode(profile, fresh(), replacement.id, PlaybackField.POSITION, direction)
            }
        }
        rejected(ServerError.STALE) {
            manager.syncEpisode(profile, fresh(), replacement.id, PlaybackField.PLAYED, PUSH)
        }
        assertEquals(1, manager.importEpisodes(profile, fresh(), setOf(second.id)))
        jelly.episodePage = EpisodePage(listOf(pilot.copy(title = "Different")), null)
        assertEquals(setOf(pilot.id), fresh().identityConflicts)
        assertTrue(jelly.fieldWrites.isEmpty())
        assertTrue(jelly.playedWrites.isEmpty())
        jelly.episodePage = EpisodePage(listOf(pilot), null)
        assertTrue(fresh().identityConflicts.isEmpty())
        manager.syncEpisode(profile, fresh(), pilot.id, PlaybackField.POSITION, PULL)
        assertEquals(listOf(LocalEpisode(1, 1, true, 2), LocalEpisode(1, 2, false, 1)),
            library.servers.episodeStates(show))
    }

    @Test
    fun bothServersRecheckEpisodeIdentityAndProgressForWatchedAndPositionActions() {
        for (kind in listOf(ServerKind.JELLYFIN, ServerKind.EMBY)) withLibrary {
            val api = if (kind == ServerKind.JELLYFIN) jelly else emby
            val original = pilot.copy(played = false, positionTicks = 0)
            api.remote = api.remote.copy(kind = MediaKind.SERIES)
            api.episodePage = EpisodePage(listOf(original), null)
            val profile = link(api)
            val show = binding(profile)
            suspend fun fresh() = manager.episodes(profile, show, 0)
            assertEquals(1, manager.importEpisodes(profile, fresh(), setOf(original.id)))
            library.series.saveProgress(show.ref.id, 1, 1, 9)
            api.episodePage = EpisodePage(listOf(pilot), null)
            val manual = fresh()
            val marks = manager.previewWatched(profile)
            val selected = setOf(marks.items.single().id)
            api.episodePage = EpisodePage(listOf(pilot.copy(title = "Edited remotely")), null)
            rejected(ServerError.STALE) { manager.syncEpisode(profile, manual, pilot.id, PlaybackField.POSITION, PULL) }
            assertEquals(WatchedResult(0, 1), manager.confirmWatched(profile, marks, selected))
            assertTrue(manager.previewWatched(profile).items.isEmpty())

            api.episodePage = EpisodePage(listOf(pilot), null)
            val corrected = manager.previewWatched(profile)
            val earlier = fresh()
            library.series.saveProgress(show.ref.id, 1, 1, 11)
            rejected(ServerError.STALE) { manager.syncEpisode(profile, earlier, pilot.id, PlaybackField.POSITION, PULL) }
            assertEquals(WatchedResult(0, 1), manager.confirmWatched(profile, corrected, setOf(corrected.items.single().id)))
            assertEquals(listOf(LocalEpisode(1, 1, false, 11)), library.servers.episodeStates(show))
            assertTrue(api.playedWrites.isEmpty())
            assertTrue(api.fieldWrites.isEmpty())
        }
    }

    @Test
    fun jellyfinSeriesRatingVerifiesReadbackAndPreservesEpisodesAndNotes() = withLibrary {
        jelly.remote = jelly.remote.copy(kind = MediaKind.SERIES, rating = 15)
        val profile = link()
        val id = binding(profile).ref.id
        val details = SeriesDraft("Example", 17, favorite = true, note = "Private")
        library.series.editSeries(id, details)
        library.series.recordEpisode(id, 1, 1, WatchDraft(null, "History"))
        library.series.saveProgress(id, 1, 1, 11)
        val original = library.series.entries.first().single()
        val field = PlaybackField.RATING
        jelly.ignoreWrite = true
        val pending = review(profile)
        rejected(ServerError.STALE) { manager.syncField(profile, pending, field, PUSH) }
        rejected(ServerError.STALE) { manager.syncField(profile, pending, field, PUSH) }
        assertEquals(15, jelly.remote.rating)
        jelly.ignoreWrite = false
        manager.syncField(profile, review(profile), field, PUSH)
        assertEquals(17, jelly.remote.rating)
        assertEquals(false, jelly.remote.favorite)
        jelly.remote = jelly.remote.copy(rating = 13)
        manager.syncField(profile, review(profile), field, PULL)
        assertEquals(original.copy(details = details.copy(rating = 13)), library.series.entries.first().single())
        assertEquals(listOf(field to 17L, field to 17L), jelly.fieldWrites)
    }

    @Test
    fun explicitTvmazeLinkSurvivesRestartAndUnlinkRetainsAllPersonalData() = withLibrary {
        jelly.remote = jelly.remote.copy(kind = MediaKind.SERIES)
        jelly.episodePage = EpisodePage(listOf(pilot), null)
        val profile = link()
        val show = binding(profile)
        library.enrichment.link(show.ref, MetadataCandidate(ProviderId.TVMAZE, "42", "Example", "", "und",
            "https://www.tvmaze.com/shows/42"))
        val episode = CatalogEpisode("17", 1, 1, "Local title", null)
        library.series.appendEpisodes(show.ref.id, EpisodeCatalog(ProviderId.TVMAZE, "42", listOf(episode), 0), setOf("17"))
        library.series.saveProgress(show.ref.id, 1, 1, 7)
        val before = library.series.entries.first()
        suspend fun fresh() = manager.episodes(profile, show, 0)
        val review = fresh()
        assertTrue(review.identities.single().fromTvmaze)
        assertNull(review.identityFor(pilot)?.remoteId)
        assertTrue(manager.previewWatched(profile).items.isEmpty())
        rejected(ServerError.STALE) { manager.syncEpisode(profile, review, pilot.id, PlaybackField.POSITION, PULL) }
        val approved = fresh()
        rejected(ServerError.STALE) { manager.setEpisodeLink(profile, approved.copy(), pilot.id, true) }
        manager.setEpisodeLink(profile, approved, pilot.id, true)
        rejected(ServerError.STALE) { manager.setEpisodeLink(profile, approved, pilot.id, false) }
        restart()
        manager.reconnect(profile, "synthetic")
        assertTrue(fresh().identityFor(pilot)!!.matches(pilot))
        val watched = manager.previewWatched(profile)
        assertEquals(1, watched.items.size)
        val moved = pilot.copy(number = 2)
        jelly.episodePage = EpisodePage(listOf(moved), null)
        rejected(ServerError.STALE) { manager.setEpisodeLink(profile, fresh(), moved.id, true) }
        manager.setEpisodeLink(profile, fresh(), moved.id, false)
        rejected(ServerError.STALE) { manager.confirmWatched(profile, watched, setOf(watched.items.single().id)) }
        assertTrue(library.servers.watchedLinks(show).isEmpty())
        jelly.episodePage = EpisodePage(listOf(pilot), null)
        rejected(ServerError.STALE) { manager.syncEpisode(profile, fresh(), pilot.id, PlaybackField.POSITION, PULL) }
        assertEquals(before, library.series.entries.first())
        assertTrue(jelly.fieldWrites.isEmpty())
        assertTrue(jelly.playedWrites.isEmpty())
    }

    @Test
    fun offlineEpisodeUnlinkNeedsFreshConsentAndNeverAssumesThatUnlistedMeansDeleted() = withLibrary {
        jelly.remote = jelly.remote.copy(kind = MediaKind.SERIES)
        jelly.episodePage = EpisodePage(listOf(pilot, second), null)
        val profile = link()
        val show = binding(profile)
        val page = manager.episodes(profile, show, 0)
        manager.importEpisodes(profile, page, setOf(pilot.id, second.id))
        jelly.episodePage = EpisodePage(listOf(second), 40)
        val partial = manager.episodes(profile, show, 0)
        assertEquals(2, partial.identities.size)
        val another = login("Bob")
        manager.signOut(profile)
        jelly.itemError = ServerError.OFFLINE
        val reads = jelly.episodeOffsets.toList()
        suspend fun saved() = manager.savedEpisodeLinks(profile, show)
        val before = saved()
        assertEquals(2, before.rows.size)
        val target = before.rows.single { it.remoteId == pilot.id }
        rejected(ServerError.STALE) { manager.unlinkSavedEpisode(another, before, target.localId) }
        rejected(ServerError.STALE) {
            manager.unlinkSavedEpisode(profile, SavedEpisodeLinks(show, before.rows), target.localId)
        }
        val changed = saved()
        rejected(ServerError.STALE) { manager.unlinkSavedEpisode(profile, before, target.localId) }
        library.series.recordEpisode(show.ref.id, 1, 1, WatchDraft(null, "Private rewatch"))
        library.series.saveProgress(show.ref.id, 1, 1, 22)
        rejected(ServerError.STALE) { manager.unlinkSavedEpisode(profile, changed, target.localId) }
        val original = library.series.entries.first()
        val approved = saved()
        manager.unlinkSavedEpisode(profile, approved, target.localId)
        rejected(ServerError.STALE) { manager.unlinkSavedEpisode(profile, approved, approved.rows.last().localId) }
        assertEquals(second.id, saved().rows.single().remoteId)
        assertEquals(1, manager.bindings(profile).size)
        assertEquals(original, library.series.entries.first())
        assertEquals(reads, jelly.episodeOffsets)
        assertTrue(jelly.playedWrites.isEmpty())
        assertTrue(jelly.fieldWrites.isEmpty())
        restart()
        assertEquals(second.id, saved().rows.single().remoteId)
        assertEquals(original, library.series.entries.first())
    }

    @Test
    fun manualLinkRequiresFreshRemoteAndLocalDetailsAndCannotReplaceAnotherBinding() = withLibrary {
        emby.remote = emby.remote.copy(kind = MediaKind.SERIES)
        emby.episodePage = EpisodePage(listOf(pilot), null)
        val profile = link(emby)
        val show = binding(profile)
        library.series.recordEpisode(show.ref.id, 1, 1, WatchDraft(null, "Private"))
        suspend fun fresh() = manager.episodes(profile, show, 0)
        val edited = fresh()
        library.series.saveEpisodeDetails(show.ref.id, 1, 1, "Personal title", null)
        rejected(ServerError.STALE) { manager.setEpisodeLink(profile, edited, pilot.id, true) }
        val before = library.series.entries.first()
        val changed = fresh()
        emby.episodePage = EpisodePage(listOf(pilot.copy(positionTicks = 0)), null)
        rejected(ServerError.STALE) { manager.setEpisodeLink(profile, changed, pilot.id, true) }
        assertTrue(library.servers.watchedLinks(show).isEmpty())
        manager.setEpisodeLink(profile, fresh(), pilot.id, true)
        val replacement = pilot.copy(id = "another")
        emby.episodePage = EpisodePage(listOf(replacement), null)
        rejected(ServerError.STALE) { manager.setEpisodeLink(profile, fresh(), replacement.id, true) }
        assertEquals(pilot.id, library.servers.watchedLinks(show).single().remoteId)
        manager.setEpisodeLink(profile, fresh(), replacement.id, false)
        assertTrue(library.servers.watchedLinks(show).isEmpty())
        assertEquals(before, library.series.entries.first())
        assertTrue(emby.playedWrites.isEmpty())
    }

    @Test
    fun episodePositionChecksBothSidesAndPreservesLocalViewingHistory() = withLibrary {
        jelly.remote = jelly.remote.copy(kind = MediaKind.SERIES)
        jelly.episodePage = EpisodePage(listOf(pilot), null)
        val profile = link()
        val show = binding(profile)
        val position = PlaybackField.POSITION
        library.series.recordEpisode(show.ref.id, 1, 1, WatchDraft(null, "Keep"))
        suspend fun fresh() = manager.episodes(profile, show, 0)
        rejected(ServerError.STALE) { manager.syncEpisode(profile, fresh(), pilot.id, position, PUSH) }
        manager.setEpisodeLink(profile, fresh(), pilot.id, link = true)
        val pending = fresh()
        library.series.saveProgress(show.ref.id, 1, 1, 5)
        rejected(ServerError.STALE) { manager.syncEpisode(profile, pending, pilot.id, position, PUSH) }
        val old = fresh()
        jelly.episodePage = EpisodePage(listOf(pilot.copy(positionTicks = 0)), null)
        rejected(ServerError.STALE) { manager.syncEpisode(profile, old, pilot.id, position, PUSH) }
        assertTrue(jelly.fieldWrites.isEmpty())
        manager.syncEpisode(profile, fresh(), pilot.id, position, PUSH)
        assertEquals(3_000_000_000L, jelly.episodePage.items.single().positionTicks)
        jelly.episodePage = EpisodePage(listOf(pilot), null)
        manager.syncEpisode(profile, fresh(), pilot.id, position, PULL)
        val episode = library.series.entries.first().single().seasons.single().episodes.single()
        assertEquals(2, episode.progressMinutes)
        assertEquals("Keep", episode.watches.single().note)
    }

    @Test
    fun shelfMovieUsesOnlyTheLinkedSessionWithoutConsumingPreviewConsent() = withLibrary {
        val profile = link()
        val row = binding(profile)
        val manual = manager.previewPoster(profile, row)
        val other = login("Bob")
        kotlinx.coroutines.withTimeout(10_000) {
            val images = manager.shelfPoster(row.ref).produceIn(this)
            try {
                val image = assertNotNull(images.receive())
                assertEquals(ArtworkSource.SERVER, image.source)
                assertEquals(profile.id + ":" + row.remoteId, image.linkedId)
                assertNull(image.url)
                assertNotNull(image.bytes)
                assertNull(library.enrichment.artwork(row.ref).first())
                rejected(ServerError.STALE) { manager.confirmPoster(profile, row, image, library.enrichment) }
                assertTrue(manager.posterActive(profile, manual).first())
                manager.signOut(profile)
                assertNull(images.receive())
                assertEquals(setOf(other.id), manager.connected.first())
                manager.reconnect(profile, "synthetic")
                assertNotNull(images.receive())
                manager.unlink(profile, row)
                assertNull(images.receive())
                assertEquals(3, jelly.posterReads)
                assertNull(library.enrichment.artwork(row.ref).first())
            } finally {
                images.cancel()
            }
        }
    }

    @Test
    fun shelfSeriesPreviewExpiresAndRejectsReusedOrConflictingServerIds() = withLibrary {
        emby.remote = emby.remote.copy(kind = MediaKind.SERIES, externalIds = mapOf("tmdb" to "12", "tvdb" to "134"))
        val profile = link(emby)
        val row = binding(profile)
        val original = emby.remote
        emby.remote = original.copy(externalIds = mapOf("tvdb" to "135"))
        assertNull(manager.shelfPoster(row.ref).first())
        assertEquals(0, emby.posterReads)
        emby.remote = original
        emby.posterLifetime = 500L
        kotlinx.coroutines.withTimeout(10_000) {
            val images = manager.shelfPoster(row.ref).produceIn(this)
            try {
                assertNotNull(images.receive())
                assertNull(images.receive())
            } finally {
                images.cancel()
            }
        }
        emby.itemError = ServerError.ITEM_UNAVAILABLE
        assertEquals(1, manager.runSync(profile).conflicts)
        emby.itemError = null
        assertNull(manager.shelfPoster(row.ref).first())
        assertEquals(1, emby.posterReads)
        assertNull(library.enrichment.artwork(row.ref).first())
        assertTrue(emby.favoriteWrites.isEmpty() && emby.playedWrites.isEmpty() && emby.fieldWrites.isEmpty())
    }

    @Test
    fun serverPosterChecksAccountAndBindingBeforePreviewAndIsNotSavedAutomatically() = withLibrary {
        val profile = link()
        val row = binding(profile)
        val other = login("Bob")
        rejected(ServerError.STALE) { manager.previewPoster(other, row) }
        rejected(ServerError.STALE) { manager.previewPoster(profile, row.copy(remoteTitle = "Changed")) }
        assertEquals(0, jelly.posterReads)
        val artwork = manager.previewPoster(profile, row)
        assertEquals(ArtworkSource.SERVER, artwork.source)
        assertNull(artwork.url)
        assertEquals(profile.id + ":" + row.remoteId, artwork.linkedId)
        assertEquals(12, artwork.width)
        assertNull(library.enrichment.artwork(row.ref).first())
        manager.confirmPoster(profile, row, artwork, library.enrichment)
        rejected(ServerError.STALE) { manager.confirmPoster(profile, row, artwork, library.enrichment) }
        val saved = assertNotNull(library.enrichment.artwork(row.ref).first())
        assertNull(saved.url)
        assertContentEquals(artwork.bytes, saved.bytes)
        library.enrichment.clearCache()
        assertNull(library.enrichment.artwork(row.ref).first()?.bytes)
        manager.confirmPoster(profile, row, manager.previewPoster(profile, row), library.enrichment)
        assertEquals(2, jelly.posterReads)
        manager.signOut(other)
        assertNotNull(library.enrichment.artwork(row.ref).first()?.bytes)
        manager.signOut(profile)
        assertNull(library.enrichment.artwork(row.ref).first()?.bytes)
        rejected(ServerError.AUTH) { manager.previewPoster(profile, row) }
    }

    @Test
    fun posterConsentCannotCrossLoginsAccountsOrPreviews() = withLibrary {
        val profile = link()
        val other = login("Bob")
        val row = binding(profile)
        val first = manager.previewPoster(profile, row)
        val next = manager.previewPoster(profile, row)
        manager.discardPoster(profile, first)
        assertFalse(manager.posterActive(profile, first).first())
        assertTrue(manager.posterActive(profile, next).first())
        rejected(ServerError.STALE) { manager.confirmPoster(profile, row, first, library.enrichment) }
        rejected(ServerError.STALE) { manager.confirmPoster(other, row, next, library.enrichment) }
        manager.discardPoster(profile, next)
        rejected(ServerError.STALE) { manager.confirmPoster(profile, row, next, library.enrichment) }
        val old = manager.previewPoster(profile, row)
        manager.signOut(profile)
        manager.reconnect(profile, "synthetic")
        rejected(ServerError.STALE) { manager.confirmPoster(profile, row, old, library.enrichment) }
        val changed = manager.previewPoster(profile, row)
        checkNotNull(changed.bytes)[0] = 0
        rejected(ServerError.STALE) { manager.confirmPoster(profile, row, changed, library.enrichment) }
        val expired = manager.previewPoster(profile, row)
        jelly.expiredId = profile.id
        rejected(ServerError.AUTH) { manager.confirmPoster(profile, row, expired, library.enrichment) }
        assertFalse(manager.posterActive(profile, expired).first())
        assertNull(library.enrichment.artwork(row.ref).first())
    }

    @Test
    fun signOutWaitsForAnInFlightPosterCommitAndRemovesItsCache() = withLibrary {
        val profile = link()
        val row = binding(profile)
        val image = manager.previewPoster(profile, row)
        val entered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        val delayed = object : EnrichmentStore by library.enrichment {
            override suspend fun setArtwork(ref: MediaRef, artwork: Artwork, role: ArtworkRole) {
                entered.complete(Unit)
                release.await()
                library.enrichment.setArtwork(ref, artwork, role)
            }
        }
        kotlinx.coroutines.withTimeout(10_000) {
            val saving = launch { manager.confirmPoster(profile, row, image, delayed) }
            entered.await()
            val exit = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { manager.signOut(profile) }
            assertFalse(exit.isCompleted)
            release.complete(Unit)
            saving.join()
            exit.join()
        }
        assertNull(library.enrichment.artwork(row.ref).first())
        assertFalse(profile.id in manager.connected.first())
    }

    @Test
    fun unlinkedEmbyPosterCannotBeAppliedAndExpiredTokenEndsTheSession() = withLibrary {
        val profile = link(emby)
        val row = binding(profile)
        val art = manager.previewPoster(profile, row)
        emby.expiredId = profile.id
        rejected(ServerError.AUTH) { manager.previewPoster(profile, row) }
        assertFalse(profile.id in manager.connected.first())
        manager.unlink(profile, row)
        assertFails { library.enrichment.setArtwork(row.ref, art) }
        assertNull(library.enrichment.artwork(row.ref).first())
    }

    @Test
    fun discoveringNewMediaNeverImportsOrMovesTheBatchCheckpoint() = withLibrary {
        val (profile, view) = resumeAfterFirstPage()
        val original = library.servers.checkpoints(profile.id)
        val known = manager.discover(profile, view, 0)
        assertTrue(known.rows.all { it.match == MatchKind.LINKED })
        val found = manager.discover(profile, view, 2).rows.single()
        assertEquals(MatchKind.NEW, found.match)
        val unapproved = ImportChoice(found.item, null, found)
        rejected(ServerError.STALE) { manager.importItems(profile, view, listOf(unapproved)) }
        assertEquals(2, library.movies.entries.first().size)
        assertEquals(original, library.servers.checkpoints(profile.id))
        val linked = manager.previewDiscovery(profile, view, 0).rows.first()
        rejected(ServerError.STALE) {
            manager.importItems(profile, view, listOf(ImportChoice(linked.item, linked.candidates.first().id, linked)))
        }
        val row = manager.previewDiscovery(profile, view, 2).rows.single()
        rejected(ServerError.STALE) { manager.importItems(profile, view, emptyList()) }
        rejected(ServerError.STALE) { manager.importItems(profile, view, listOf(unapproved)) }
        assertEquals(1, manager.importItems(profile, view, listOf(ImportChoice(row.item, null, row))).created)
        assertEquals(original, library.servers.checkpoints(profile.id))
        assertEquals(MatchKind.LINKED, manager.discover(profile, view, 2).rows.single().match)
        assertTrue(jelly.favoriteWrites.isEmpty() && jelly.playedWrites.isEmpty() && jelly.fieldWrites.isEmpty())
    }

    @Test
    fun discoveryKeepsConcurrentPreviewsIsolatedEvenWithIdenticalRemoteItems() = withLibrary {
        val alice = login("Alice")
        val bob = login("Bob")
        val view = manager.views(alice).first()
        val sameView = manager.views(bob).first()
        val aliceRow = manager.previewDiscovery(alice, view, 0).rows.single()
        val bobRow = manager.preview(bob, sameView, 0).rows.single()
        assertEquals(aliceRow, bobRow)
        manager.discover(alice, view, 0)
        manager.discover(bob, sameView, 0)
        rejected(ServerError.STALE) {
            manager.importItems(bob, sameView, listOf(ImportChoice(aliceRow.item, null, aliceRow)))
        }
        rejected(ServerError.STALE) {
            manager.importItems(alice, view, listOf(ImportChoice(bobRow.item, null, bobRow)))
        }
        assertEquals(1, manager.importItems(alice, view, listOf(ImportChoice(aliceRow.item, null, aliceRow))).created)
        assertTrue(manager.bindings(bob).isEmpty())
        assertEquals(1, manager.bindings(alice).size)
    }

    @Test
    fun embyDoesNotWriteUnsupportedFieldsAndAnyPlaybackChangeInvalidatesFavoriteConsent() = withLibrary {
        val profile = link(emby)
        val movie = binding(profile).ref.id
        library.movies.setPosition(movie, 90)
        library.movies.setRating(movie, 16)
        library.movies.setFavorite(movie, true)
        for (field in listOf(PlaybackField.RATING, PlaybackField.POSITION)) {
            rejected(ServerError.UNSUPPORTED) { manager.syncField(profile, review(profile), field, PUSH) }
        }
        val consent = review(profile)
        emby.remote = emby.remote.copy(positionTicks = 500)
        rejected(ServerError.STALE) { manager.syncFavorite(profile, consent, PUSH) }
        assertTrue(emby.fieldWrites.isEmpty())
        assertTrue(emby.favoriteWrites.isEmpty())
        assertTrue(emby.playedWrites.isEmpty())
    }

    @Test
    fun historyPreviewRequiresCurrentSessionAndCanOnlyBeSubmittedOnce() = withLibrary {
        val profile = link()
        val other = login("Bob")
        val file = """{"service":"JELLYFIN","serverId":"server","userId":"Alice","events":[
            {"eventId":"watch","type":"Movie","itemId":"42","completedAt":"2025-01-01T12:00:00Z"}
        ]}"""
        val preview = manager.previewEvents(profile, file)
        val selected = setOf("watch")
        rejected(ServerError.STALE) { manager.importEvents(other, preview, selected) }
        jelly.expiredId = profile.id
        rejected(ServerError.AUTH) { manager.importEvents(profile, preview, selected) }
        assertTrue(library.movies.entries.first().single().watches.isEmpty())
        jelly.expiredId = null
        manager.reconnect(profile, "synthetic")
        rejected(ServerError.STALE) { manager.importEvents(profile, preview, selected) }
        val fresh = manager.previewEvents(profile, file)
        assertEquals(1, manager.importEvents(profile, fresh, selected))
        rejected(ServerError.STALE) { manager.importEvents(profile, fresh, selected) }
        assertEquals(1, library.movies.entries.first().single().watches.size)
    }
}
