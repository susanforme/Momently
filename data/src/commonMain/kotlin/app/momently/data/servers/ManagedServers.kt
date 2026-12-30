package app.momently.data.servers

import app.momently.data.ShelfPosterStore
import app.momently.data.privateHttpClient
import app.momently.media.*
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.uuid.Uuid

// Foreground and OS workers can rotate and reject tokens on different connections.
private val credentialChanges = Mutex()

private fun unsupported(): Nothing = throw ServerFailure(ServerError.UNSUPPORTED)
private fun stale(): Nothing = throw ServerFailure(ServerError.STALE)

private class PendingImport(
    val viewId: String,
    val offset: Int,
    val rows: List<ImportMatch>,
    val next: ImportCheckpoint?,
    val discovery: Boolean,
)

// Keep the confirmation bound to an exact login and an immutable copy of the previewed bytes.
private class PosterConsent(val row: ServerBinding, val artwork: Artwork) {
    val original = checkNotNull(artwork.bytes).copyOf()
}

private class Connection(val api: ServerApi, val session: ServerSession) {
    // Queue cards separately so sign-out and interactive reviews wait for at most one card.
    val shelfReads = Mutex()
    val poster = MutableStateFlow<PosterConsent?>(null)
    val unavailable = MutableStateFlow<UnavailableLink?>(null)
    var views: List<ServerView> = emptyList()
    var preview: PendingImport? = null
    var history: HistoryPreview? = null
    var review: FavoriteReview? = null
    var episodes: EpisodeReview? = null
    var watchedToken: String? = null
    var embyPosition: Boolean? = null
}

private class PendingEpisodeLinks(binding: ServerBinding, rows: List<EpisodeIdentity>) : SavedEpisodeLinks(binding, rows) {
    val issued = rows.associateBy { it.localId }
    val token = Uuid.random().toString()
}

/** One manager per open local library. Secrets are persisted only by explicit consent. */
class ManagedServers internal constructor(
    private val store: ServerStore,
    private val adapter: (ServerKind) -> ServerApi,
    private val dispose: () -> Unit = {},
    private val vault: TokenVault? = null,
    private val schedule: (Boolean) -> Unit = {},
) : ServerManager {
    private val logins = Mutex()
    private val episodeLinkTokens = MutableStateFlow<Map<String, String>>(emptyMap())
    private val scheduling = Mutex()
    private val locks = MutableStateFlow<Map<String, Mutex>>(emptyMap())

    // Serialize consent, sign-out and requests for one account without blocking other servers.
    private fun account(profile: ServerProfile) = locks.updateAndGet { current ->
        if (profile.id in current) current else current + (profile.id to Mutex())
    }.getValue(profile.id)

    private val connections = MutableStateFlow<Map<String, Connection>?>(emptyMap())
    override val connected = connections.map { it.orEmpty().keys }.distinctUntilChanged()
    override val profiles = store.profiles

    private val runner = SyncRunner(
        store,
        connect = { profile -> account(profile).withLock { restore(profile) } },
        fetch = { profile, id -> online(profile) { api.item(session, id) } },
    )
    override val progress = runner.progress.asStateFlow()
    override suspend fun status(profile: ServerProfile) = store.status(profile.id)

    private suspend fun <T> secure(action: suspend TokenVault.() -> T): T = try {
        credentialChanges.withLock { checkNotNull(vault).action() }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        throw ServerFailure(ServerError.VAULT)
    }

    private suspend fun reject(profile: ServerProfile, token: String) {
        if (status(profile).options.remember) secure {
            // A late 401 from a worker must never remove a new interactive login.
            if (read(profile) == token) delete(profile)
        }
    }

    private suspend fun restore(profile: ServerProfile) {
        checkSaved(profile)
        connections.value?.get(profile.id)?.let {
            if (it.session.profile != profile) throw ServerFailure(ServerError.ACCOUNT)
            return
        }
        if (!status(profile).options.remember) throw ServerFailure(ServerError.AUTH)
        val token = secure { read(profile) } ?: throw ServerFailure(ServerError.AUTH)
        val api = adapter(profile.kind)
        val session = try {
            api.restore(profile, token).also {
                if (it.profile != profile) throw ServerFailure(ServerError.ACCOUNT)
            }
        } catch (failure: ServerFailure) {
            if (failure.reason == ServerError.AUTH || failure.reason == ServerError.ACCOUNT) reject(profile, token)
            throw failure
        }
        if (!status(profile).options.remember || secure { read(profile) } != token) stale()
        attach(api, session)
    }

    private suspend fun reschedule() = scheduling.withLock {
        schedule(profiles.first().any { status(it).options.intervalMinutes > 0 })
    }

    private suspend fun saveOptions(profile: ServerProfile, options: SyncOptions) = withContext(NonCancellable) {
        val old = status(profile).options
        if (options.remember && !old.remember) {
            val session = connections.value?.get(profile.id)?.session ?: throw ServerFailure(ServerError.AUTH)
            if (session.profile != profile) throw ServerFailure(ServerError.ACCOUNT)
            secure { write(profile, session.token) }
            try {
                store.configure(profile.id, options)
            } catch (failure: Exception) {
                secure { delete(profile) }
                throw failure
            }
        } else {
            if (!options.remember && old.remember) secure { delete(profile) }
            store.configure(profile.id, options)
        }
        reschedule()
    }

    override suspend fun configure(profile: ServerProfile, options: SyncOptions) = account(profile).withLock {
        checkSaved(profile)
        saveOptions(profile, options)
    }

    override suspend fun runSync(profile: ServerProfile): SyncReport {
        checkSaved(profile)
        return runner.run(profile, manual = true)
    }

    private fun Connection.watchedSync() = WatchedSync(
        store,
        movie = { verifyItem(it) },
        page = { row, offset -> episodePage(row, offset) },
        mark = { id -> api.markPlayed(session, id) },
    )

    override suspend fun previewWatched(profile: ServerProfile): WatchedPreview {
        account(profile).withLock { restore(profile) }
        return online(profile) {
            watchedToken = null
            watchedSync().preview(profile).also { watchedToken = it.token }
        }
    }

    override suspend fun confirmWatched(
        profile: ServerProfile, preview: WatchedPreview, selectedIds: Set<String>,
    ): WatchedResult = online(profile) {
        if (preview !is PendingWatched || watchedToken != preview.token) stale()
        // Bind a single decision to this connection. Never persist or replay it on reconnect.
        watchedToken = null
        watchedSync().confirm(profile, preview, selectedIds.toSet())
    }

    internal suspend fun runDue() = runner.due()

    suspend fun maintain() {
        var startup = true
        while (currentCoroutineContext().isActive) {
            try {
                if (startup) {
                    reschedule()
                    profiles.first().forEachAccount { profile ->
                        val status = status(profile)
                        if (status.options.remember && (status.options.intervalMinutes == 0 || status.nextAt > nowMillis())) {
                            try {
                                account(profile).withLock { restore(profile) }
                            } catch (_: ServerFailure) {
                                // Keep the profile available for manual reauthentication when offline.
                            }
                        }
                    }
                    startup = false
                }
                runDue()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A transient platform or database error must not terminate the foreground timer.
            }
            delay(60_000)
        }
    }

    private suspend fun checkSaved(profile: ServerProfile) {
        if (profile !in profiles.first()) throw ServerFailure(ServerError.ACCOUNT)
    }

    private fun attach(api: ServerApi, session: ServerSession) {
        connections.update { current -> current?.plus(session.profile.id to Connection(api, session)) ?: stale() }
    }

    private suspend fun release(api: ServerApi, session: ServerSession) {
        try {
            api.logout(session)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: ServerFailure) {
            // A disconnected server cannot prevent local sign-out or removal.
        }
    }

    override suspend fun login(
        kind: ServerKind, name: String, baseUrl: String, username: String, password: String,
    ) = logins.withLock {
        if (connections.value == null) stale()
        if (name.isBlank() || username.isBlank()) throw ServerFailure(ServerError.ACCOUNT)
        val url = serverBaseUrl(kind, baseUrl)
        if (profiles.first().any { it.kind == kind && it.baseUrl == url && it.username.equals(username.trim(), true) }) {
            throw ServerFailure(ServerError.DUPLICATE)
        }
        val api = adapter(kind)
        val session = api.authenticate(Uuid.random().toString(), name.trim(), url, username.trim(), password)
        try {
            store.save(session.profile)
            attach(api, session)
            session.profile
        } catch (failure: Exception) {
            release(api, session)
            throw failure
        }
    }

    override suspend fun reconnect(profile: ServerProfile, password: String) = account(profile).withLock {
        checkSaved(profile)
        if (connections.value?.containsKey(profile.id) != false) stale()
        val api = adapter(profile.kind)
        val session = api.authenticate(profile.id, profile.name, profile.baseUrl, profile.username, password)
        if (session.profile.copy(username = profile.username) != profile) {
            release(api, session)
            throw ServerFailure(ServerError.ACCOUNT)
        }
        try {
            if (status(profile).options.remember) secure { write(profile, session.token) }
            attach(api, ServerSession(profile, session.token, session.sessionId))
        } catch (failure: Exception) {
            release(api, session)
            throw failure
        }
    }

    private suspend fun detach(profile: ServerProfile) {
        episodeLinkTokens.update { it - profile.id }
        val active = connections.value?.get(profile.id) ?: return
        connections.update { it?.minus(profile.id) }
        release(active.api, active.session)
    }

    override suspend fun signOut(profile: ServerProfile) = account(profile).withLock {
        checkSaved(profile)
        saveOptions(profile, SyncOptions())
        try {
            store.clearPosters(profile.id)
        } finally {
            detach(profile)
        }
    }

    override suspend fun remove(profile: ServerProfile) = account(profile).withLock {
        checkSaved(profile)
        saveOptions(profile, SyncOptions())
        store.remove(profile.id)
        detach(profile)
    }

    private suspend fun <T> online(profile: ServerProfile, action: suspend Connection.() -> T): T = account(profile).withLock {
        val active = connections.value?.get(profile.id) ?: throw ServerFailure(ServerError.AUTH)
        if (active.session.profile != profile) throw ServerFailure(ServerError.ACCOUNT)
        try {
            active.action()
        } catch (failure: ServerFailure) {
            if (failure.reason == ServerError.AUTH || failure.reason == ServerError.ACCOUNT) {
                connections.update { it?.minus(profile.id) }
                reject(profile, active.session.token)
            }
            throw failure
        }
    }

    override suspend fun previewEvents(profile: ServerProfile, document: String) = online(profile) {
        history = null
        store.previewEvents(profile, document).also { history = it }
    }

    override suspend fun importEvents(profile: ServerProfile, review: HistoryPreview, selected: Set<String>) = online(profile) {
        if (history !== review) stale()
        history = null
        val ids = selected.toSet()
        if (api.restore(profile, session.token).profile != profile) throw ServerFailure(ServerError.ACCOUNT)
        store.importEvents(profile, review, ids)
    }

    override suspend fun findLocal(kind: MediaKind, query: String) = store.findLocal(kind, query)

    override suspend fun views(profile: ServerProfile) = online(profile) {
        preview = null
        val saved = store.checkpoints(profile.id)
        api.views(session).map { it.copy(resumeOffset = saved[it.id]?.nextOffset) }.also { views = it }
    }

    private suspend fun Connection.loadPage(view: ServerView, offset: Int): ServerPage {
        if (views.none { it.id == view.id && it.name == view.name && it.music == view.music }) stale()
        return if (view.music) api.tracks(session, view.id, offset) else api.items(session, view.id, offset)
    }

    private suspend fun Connection.matchPage(view: ServerView, offset: Int): ImportPage {
        if (offset < 0 || views.none { it.id == view.id && it.name == view.name }) stale()
        val page = loadPage(view, offset)
        val rows = store.preview(session.profile.id, page.items)
        return ImportPage(rows, page.nextOffset, page.total)
    }

    override suspend fun discover(profile: ServerProfile, view: ServerView, offset: Int) = online(profile) {
        matchPage(view, offset)
    }

    override suspend fun previewDiscovery(profile: ServerProfile, view: ServerView, offset: Int) =
        prepareImport(profile, view, offset, discovery = true)

    override suspend fun preview(profile: ServerProfile, view: ServerView, offset: Int) =
        prepareImport(profile, view, offset, discovery = false)

    private suspend fun prepareImport(profile: ServerProfile, view: ServerView, offset: Int, discovery: Boolean) = online(profile) {
        preview = null
        if (views.none { it.id == view.id && it.name == view.name }) stale()
        if (!discovery && offset > 0) {
            val saved = store.checkpoints(profile.id)[view.id]
            if (saved?.nextOffset == offset) {
                // Offset pagination can shift after a server rescan. Check the boundary before resuming.
                val boundary = loadPage(view, offset - 1)
                if (boundary.items.firstOrNull()?.id != saved.lastRemoteId) stale()
            }
        }
        val page = matchPage(view, offset)
        val next = page.nextOffset?.let { ImportCheckpoint(it, page.rows.last().item.id) }
        preview = PendingImport(view.id, offset, page.rows, next, discovery)
        page
    }

    override suspend fun importItems(profile: ServerProfile, view: ServerView, choices: List<ImportChoice>) =
        online(profile) {
            val pending = preview ?: stale()
            if (pending.viewId != view.id) stale()
            if (pending.discovery && (choices.isEmpty() || choices.any { it.expected?.match == MatchKind.LINKED })) stale()
            for (choice in choices) {
                val row = choice.expected ?: stale()
                // Identical metadata can appear on multiple accounts or in a read-only scan.
                // Only accept the row instance returned by this account's active import preview.
                if (row.item != choice.item || pending.rows.none { it === row } || row.match == MatchKind.CONFLICT) stale()
            }
            if (choices.isEmpty() && (pending.next != null || view.id !in store.checkpoints(profile.id))) stale()
            // Verify the reviewed identities and page boundary before advancing the cursor.
            val fresh = loadPage(view, pending.offset)
            val previous = pending.rows.map { it.item }
            if (fresh.nextOffset != pending.next?.nextOffset || fresh.items.map { it.id } != previous.map { it.id } ||
                choices.any { it.item !in fresh.items }
            ) {
                preview = null
                stale()
            }
            store.apply(profile.id, view.id, choices, pending.next, preserveCheckpoint = pending.discovery).also { preview = null }
        }

    override suspend fun bindings(profile: ServerProfile) = account(profile).withLock {
        checkSaved(profile)
        store.bindings(profile.id)
    }

    override suspend fun unlink(profile: ServerProfile, expected: ServerBinding): Unit = account(profile).withLock {
        checkSaved(profile)
        if (expected.profileId != profile.id) stale()
        store.unlink(expected)
        episodeLinkTokens.update { it - profile.id }
        connections.value?.get(profile.id)?.let {
            it.review = null
            it.unavailable.value = null
            it.episodes = null
            if (it.poster.value?.row == expected) it.poster.value = null
        }
    }

    private suspend fun Connection.verifyItem(expected: ServerBinding): RemoteItem {
        if (expected.profileId != session.profile.id) stale()
        val remote = api.item(session, expected.remoteId)
        if (remote.kind != expected.ref.kind || remote.id != expected.remoteId || remote.title != expected.remoteTitle) stale()
        store.verifyBinding(expected, remote)
        return remote
    }

    override suspend fun previewPoster(profile: ServerProfile, expected: ServerBinding): Artwork = online(profile) {
        if (expected.ref.kind != MediaKind.MOVIE && expected.ref.kind != MediaKind.SERIES) unsupported()
        poster.value = null
        // Image endpoints can serve public data. First prove this user can read the bound item.
        verifyItem(expected)
        downloadPoster(expected.remoteId).also { poster.value = PosterConsent(expected, it) }
    }

    private suspend fun Connection.downloadPoster(remoteId: String): Artwork {
        val image = api.poster(session, remoteId)
        return try {
            inspectArtwork(image.bytes, ArtworkSource.SERVER).copy(
                linkedId = session.profile.id + ":" + remoteId, expiresAtMillis = image.expiresAt,
            )
        } catch (_: IllegalArgumentException) {
            throw ServerFailure(ServerError.RESPONSE)
        }
    }

    /** A visible card can borrow an authenticated image but never receives consent to save it. */
    fun shelfPoster(ref: MediaRef): Flow<Artwork?> {
        if (ref.kind != MediaKind.MOVIE && ref.kind != MediaKind.SERIES) return flowOf(null)
        val links = (store as? ShelfPosterStore)?.shelfPosterLinks(ref) ?: return flowOf(null)
        return channelFlow<Artwork?> {
            var showing = false
            combine(connections, links) { active, rows ->
                rows.mapNotNull { row ->
                    val owner = active?.get(row.profile.id) ?: return@mapNotNull null
                    if (owner.session.profile == row.profile) row to owner else null
                }
            }.distinctUntilChanged().collectLatest { candidates ->
                // Never show the previous account's bytes while a replacement is loading.
                if (showing) send(null)
                showing = false
                for ((link, owner) in candidates) {
                    val artwork = try {
                        owner.shelfReads.withLock {
                            online(link.profile) {
                                if (this !== owner) stale()
                                // Primary image endpoints may be public even when the item is private.
                                if (!link.matches(api.item(session, link.remoteId))) stale()
                                downloadPoster(link.remoteId)
                            }
                        }
                    } catch (_: ServerFailure) {
                        continue
                    }
                    val deadline = artwork.expiresAtMillis ?: continue
                    if (deadline <= nowMillis() || connections.value?.get(link.profile.id) !== owner) continue
                    showing = true
                    send(artwork)
                    delay((deadline - nowMillis()).coerceAtLeast(0))
                    showing = false
                    break
                }
                send(null)
            }
        }.buffer(0).distinctUntilChanged()
    }

    override fun posterActive(profile: ServerProfile, artwork: Artwork): Flow<Boolean> {
        val owner = connections.value?.get(profile.id) ?: return flowOf(false)
        if (owner.session.profile != profile) return flowOf(false)
        val lifetime = flow {
            val deadline = artwork.expiresAtMillis ?: 0L
            if (deadline > nowMillis()) {
                emit(true)
                delay((deadline - nowMillis()).coerceAtLeast(0))
            }
            emit(false)
        }
        return combine(connections, owner.poster, lifetime) { current, pending, fresh ->
            fresh && current?.get(profile.id) === owner && pending?.artwork === artwork
        }.distinctUntilChanged()
    }

    override fun discardPoster(profile: ServerProfile, artwork: Artwork) {
        val owner = connections.value?.get(profile.id) ?: return
        if (owner.session.profile == profile) {
            owner.poster.update { if (it?.artwork === artwork) null else it }
        }
    }

    override suspend fun confirmPoster(
        profile: ServerProfile, expected: ServerBinding, artwork: Artwork, store: EnrichmentStore,
    ) = online(profile) {
        val consent = poster.value ?: stale()
        if ((artwork.expiresAtMillis ?: 0L) <= nowMillis()) stale()
        if (consent.artwork !== artwork || consent.row != expected || expected.profileId != profile.id) stale()
        // Consume before any suspension. A failed save requires a fresh preview.
        if (!poster.compareAndSet(consent, null) || !consent.original.contentEquals(artwork.bytes)) stale()
        checkSaved(profile)
        if (api.restore(profile, session.token).profile != profile) throw ServerFailure(ServerError.ACCOUNT)
        verifyItem(expected)
        if (connections.value?.get(profile.id) !== this) stale()
        // The account mutex is held until storage finishes. A concurrent sign-out will clean up
        // this write, or it will have already invalidated the session before confirmation starts.
        store.setArtwork(expected.ref, artwork.copy(bytes = consent.original))
    }

    private suspend fun Connection.canWriteEmbyPosition(): Boolean {
        // Cache only the UI hint for this login. A write always checks the live version and account.
        if (embyPosition == null) {
            embyPosition = try {
                api.supportsEmbyPosition(session)
            } catch (failure: ServerFailure) {
                if (failure.reason == ServerError.ACCOUNT || failure.reason == ServerError.AUTH) throw failure
                false
            }
        }
        return embyPosition == true
    }

    private suspend fun Connection.read(expected: ServerBinding): FavoriteReview {
        val remote = verifyItem(expected)
        val favorite = remote.favorite ?: throw ServerFailure(ServerError.UNSUPPORTED)
        val eligible = session.profile.kind == ServerKind.EMBY && expected.ref.kind == MediaKind.MOVIE &&
            !expected.conflict && remote.played != null && remote.positionTicks != null
        return FavoriteReview(expected, favorite, remote.played, remote.positionTicks, remote.rating,
            remote.ratingUnsupported, embyPositionWrite = eligible && canWriteEmbyPosition())
    }

    override suspend fun compare(profile: ServerProfile, expected: ServerBinding) = online(profile) {
        review = null
        unavailable.value = null
        try {
            read(expected).also { review = it }
        } catch (failure: ServerFailure) {
            if (failure.reason != ServerError.ITEM_UNAVAILABLE) throw failure
            // A not-found response alone says nothing about deletion or identity.
            if (expected !in store.bindings(profile.id)) stale()
            val preview = UnavailableLink(expected)
            unavailable.value = preview
            throw ServerFailure(failure.reason, preview)
        }
    }

    override fun discardUnavailable(profile: ServerProfile, preview: UnavailableLink) {
        val active = connections.value?.get(profile.id) ?: return
        if (active.session.profile == profile) active.unavailable.compareAndSet(preview, null)
    }

    override suspend fun unlinkUnavailable(profile: ServerProfile, preview: UnavailableLink): Unit = online(profile) {
        val row = preview.binding
        if (row.profileId != profile.id || !unavailable.compareAndSet(preview, null)) stale()
        checkSaved(profile)
        if (api.restore(profile, session.token).profile != profile) throw ServerFailure(ServerError.ACCOUNT)
        try {
            api.item(session, row.remoteId)
            // The ID resolves again. Even a different work must be reviewed from scratch.
            stale()
        } catch (failure: ServerFailure) {
            if (failure.reason != ServerError.ITEM_UNAVAILABLE) throw failure
        }
        currentCoroutineContext().ensureActive()
        if (connections.value?.get(profile.id) !== this) stale()
        // This transaction also verifies that the original local snapshot is unchanged.
        store.unlink(row)
        review = null
        episodes = null
        if (poster.value?.row == row) poster.value = null
    }

    override suspend fun syncFavorite(profile: ServerProfile, review: FavoriteReview, direction: SyncDirection) =
        online(profile) {
            // Consume consent before any I/O. An interrupted write must be reconciled with a new read.
            if (this.review !== review) stale()
            this.review = null
            val binding = review.binding
            if (read(binding) != review) stale()
            val pull = direction == SyncDirection.PULL
            val target = if (pull) review.remoteFavorite else binding.localFavorite
            if (!pull && target != review.remoteFavorite) {
                api.favorite(session, binding.remoteId, target)
                if (read(binding) != review.copy(remoteFavorite = target)) stale()
            }
            store.commitFavorite(binding, target, pull)
        }

    override suspend fun syncPlayed(profile: ServerProfile, review: FavoriteReview, direction: SyncDirection) =
        online(profile) {
            if (this.review !== review) stale()
            this.review = null
            val binding = review.binding
            val pull = direction == SyncDirection.PULL
            if (binding.ref.kind != MediaKind.MOVIE ||
                watchedDirection(binding.localPlayed, review.played, review.positionTicks) != direction
            ) {
                throw ServerFailure(ServerError.UNSUPPORTED)
            }
            if (read(binding) != review) stale()
            if (!pull) {
                api.markPlayed(session, binding.remoteId)
                if (read(binding) != review.copy(played = true)) stale()
            }
            store.commitPlayed(binding, pull)
        }

    override suspend fun syncField(
        profile: ServerProfile, review: FavoriteReview, field: PlaybackField, direction: SyncDirection,
    ) {
        if (field == PlaybackField.PLAYED) return syncPlayed(profile, review, direction)
        online(profile) {
            if (this.review !== review) stale()
            this.review = null
            val binding = review.binding
            val pull = direction == SyncDirection.PULL
            if (profile.kind == ServerKind.EMBY && (field == PlaybackField.RATING || !pull && !review.embyPositionWrite)) unsupported()
            if (field == PlaybackField.RATING && review.ratingUnsupported) unsupported()
            if (read(binding) != review) stale()
            when (field) {
                PlaybackField.POSITION -> {
                    if (binding.ref.kind != MediaKind.MOVIE) unsupported()
                    val local = binding.localPositionTicks ?: unsupported()
                    val remote = review.positionTicks ?: unsupported()
                    if (!pull && remote != local) {
                        if (profile.kind == ServerKind.EMBY) {
                            api.updateEmbyPosition(session, review) { fresh -> store.verifyBinding(binding, fresh) }
                        } else {
                            api.updateField(session, binding.remoteId, field, local)
                            if (read(binding) != review.copy(positionTicks = local)) stale()
                        }
                    }
                    store.commitPosition(binding, if (pull) remote else local, pull)
                }
                PlaybackField.RATING -> if (pull) {
                    store.commitRating(binding, review.remoteRating ?: unsupported())
                } else {
                    val target = binding.localRating ?: unsupported()
                    if (target != review.remoteRating) {
                        api.updateField(session, binding.remoteId, field, target.toLong())
                        if (read(binding) != review.copy(remoteRating = target)) stale()
                    }
                }
                PlaybackField.PLAYED -> unsupported()
            }
        }
    }

    override suspend fun syncEpisode(
        profile: ServerProfile, review: EpisodeReview, remoteId: String, field: PlaybackField, direction: SyncDirection,
    ) {
        online(profile) {
            if (episodes !== review) stale()
            episodes = null
            if (remoteId in review.identityConflicts) stale()
            val row = review.page.items.singleOrNull { it.id == remoteId } ?: stale()
            val identity = review.identityFor(row)?.takeIf { it.matches(row) } ?: stale()
            val local = identity.local
            suspend fun current(): RemoteEpisode? {
                val page = episodePage(review.binding, review.offset)
                store.verifyEpisode(review.binding, identity)
                return page.items.singleOrNull { it.id == remoteId }
            }
            if (current() != row) stale()
            val pull = direction == SyncDirection.PULL
            when (field) {
                PlaybackField.RATING -> unsupported()
                PlaybackField.PLAYED -> {
                    if (watchedDirection(local.watched, row.played, row.positionTicks) != direction) unsupported()
                    if (pull) store.commitEpisode(review.binding, identity, field, 0L)
                    else {
                        api.markPlayed(session, remoteId)
                        if (current() != row.copy(played = true)) stale()
                    }
                }
                PlaybackField.POSITION -> {
                    val ticks = row.positionTicks ?: unsupported()
                    if (ticks / 600_000_000L == local.progressMinutes.toLong()) unsupported()
                    if (pull) store.commitEpisode(review.binding, identity, field, ticks)
                    else {
                        val target = local.progressMinutes * 600_000_000L
                        if (profile.kind == ServerKind.EMBY) {
                            if (!review.embyPositionWrite || row.played == null) unsupported()
                            api.updateEmbyEpisode(session, review.binding, row, target) {
                                store.verifyEpisode(review.binding, identity)
                            }
                        } else api.updateField(session, remoteId, field, target)
                        if (current() != row.copy(positionTicks = target)) stale()
                    }
                }
            }
        }
    }

    private suspend fun Connection.episodePage(binding: ServerBinding, offset: Int): EpisodePage {
        if (binding.ref.kind != MediaKind.SERIES) throw ServerFailure(ServerError.UNSUPPORTED)
        verifyItem(binding)
        val page = api.episodes(session, binding.remoteId, offset)
        val ids = page.items.groupingBy { it.id }.eachCount()
        val numbers = page.items.groupingBy { it.season to it.number }.eachCount()
        val unique = page.items.filter { ids[it.id] == 1 && numbers[it.season to it.number] == 1 }
        return page.copy(items = unique, skipped = page.skipped + page.items.size - unique.size)
    }

    override suspend fun episodes(profile: ServerProfile, expected: ServerBinding, offset: Int) = online(profile) {
        episodes = null
        val page = episodePage(expected, offset)
        val allowPosition = profile.kind == ServerKind.EMBY && !expected.conflict && canWriteEmbyPosition()
        EpisodeReview(expected, offset, page, store.episodeIdentities(expected), allowPosition).also { episodes = it }
    }

    // This review is available while signed out. Never infer remote deletion from paging or a 404.
    override suspend fun savedEpisodeLinks(profile: ServerProfile, expected: ServerBinding): SavedEpisodeLinks =
        account(profile).withLock {
            checkSaved(profile)
            if (expected.profileId != profile.id || connections.value == null) stale()
            val rows = store.episodeIdentities(expected).filter { it.remoteId != null }
            PendingEpisodeLinks(expected, rows).also { snapshot ->
                episodeLinkTokens.update { it + (profile.id to snapshot.token) }
            }
        }

    override suspend fun unlinkSavedEpisode(
        profile: ServerProfile, snapshot: SavedEpisodeLinks, localId: String,
    ): Unit = account(profile).withLock {
        checkSaved(profile)
        if (snapshot !is PendingEpisodeLinks || snapshot.binding.profileId != profile.id ||
            episodeLinkTokens.value[profile.id] != snapshot.token || connections.value == null
        ) stale()
        episodeLinkTokens.update { it - profile.id }
        val target = snapshot.issued[localId] ?: stale()
        store.unlinkSavedEpisode(snapshot.binding, target)
        connections.value?.get(profile.id)?.let {
            it.episodes = null
            it.watchedToken = null
        }
    }

    override suspend fun setEpisodeLink(
        profile: ServerProfile, review: EpisodeReview, remoteId: String, link: Boolean,
    ) {
        online(profile) {
            if (episodes !== review) stale()
            episodes = null
            val row = review.page.items.singleOrNull { it.id == remoteId } ?: stale()
            val target = review.identityFor(row) ?: stale()
            if (link && (target.remoteId != null || !target.sameNumber(row))) stale()
            if (!link && target.remoteId == null) stale()
            val page = episodePage(review.binding, review.offset)
            if (page.items.singleOrNull { it.id == remoteId } != row) stale()
            store.setEpisodeLink(review.binding, target, row, link)
            episodeLinkTokens.update { it - profile.id }
            watchedToken = null
        }
    }

    override suspend fun importEpisodes(profile: ServerProfile, review: EpisodeReview, selectedIds: Set<String>) =
        online(profile) {
            if (episodes !== review || selectedIds.isEmpty()) stale()
            episodes = null
            val chosen = review.page.items.filter { it.id in selectedIds }
            val existing = review.existing.mapTo(mutableSetOf()) { it.season to it.number }
            if (chosen.size != selectedIds.size || chosen.any { (it.season to it.number) in existing }) stale()
            val current = episodePage(review.binding, review.offset)
            if (selectedIds.any { it in review.identityConflicts } ||
                current.items.filter { it.id in selectedIds } != chosen
            ) stale()
            // The transaction checks that the ID and numbered slot are still unclaimed.
            store.addEpisodes(review.binding, chosen)
        }

    fun close() {
        connections.value = null
        dispose()
    }
}

fun openServers(
    store: ServerStore, vault: TokenVault? = null, schedule: (Boolean) -> Unit = {},
): ManagedServers {
    val client = lazy {
        privateHttpClient {
            followRedirects = false
            install(HttpTimeout) {
                requestTimeoutMillis = 25_000
                connectTimeoutMillis = 8_000
                socketTimeoutMillis = 15_000
            }
        }
    }
    return ManagedServers(store, { kind ->
        when (kind) {
            ServerKind.EMBY -> EmbyApi(client.value)
            ServerKind.JELLYFIN -> JellyfinApi(client.value)
        }
    }, { if (client.isInitialized()) client.value.close() }, vault, schedule)
}
