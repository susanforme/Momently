package app.momently.data.servers

import app.momently.media.*
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.uuid.Uuid

private fun stale(): Nothing = throw ServerFailure(ServerError.STALE)

private class PendingImport(
    val viewId: String,
    val offset: Int,
    val rows: List<ImportMatch>,
    val next: ImportCheckpoint?,
)

private class Connection(val api: ServerApi, val session: ServerSession) {
    var views: List<ServerView> = emptyList()
    var preview: PendingImport? = null
    var review: FavoriteReview? = null
    var episodes: EpisodeReview? = null
}

/** One manager per open local library. Only non-secret account details survive disposal. */
class ManagedServers internal constructor(
    private val store: ServerStore,
    private val adapter: (ServerKind) -> ServerApi,
    private val dispose: () -> Unit = {},
) : ServerManager {
    private val mutex = Mutex()
    private val connections = MutableStateFlow<Map<String, Connection>?>(emptyMap())
    override val connected = connections.map { it.orEmpty().keys }.distinctUntilChanged()
    override val profiles = store.profiles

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
    ) = mutex.withLock {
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

    override suspend fun reconnect(profile: ServerProfile, password: String) = mutex.withLock {
        checkSaved(profile)
        if (connections.value?.containsKey(profile.id) != false) stale()
        val api = adapter(profile.kind)
        val session = api.authenticate(profile.id, profile.name, profile.baseUrl, profile.username, password)
        if (session.profile.copy(username = profile.username) != profile) {
            release(api, session)
            throw ServerFailure(ServerError.ACCOUNT)
        }
        attach(api, ServerSession(profile, session.token, session.sessionId))
    }

    private suspend fun detach(profile: ServerProfile) {
        val active = connections.value?.get(profile.id) ?: return
        connections.update { it?.minus(profile.id) }
        release(active.api, active.session)
    }

    override suspend fun signOut(profile: ServerProfile) = mutex.withLock {
        checkSaved(profile)
        detach(profile)
    }

    override suspend fun remove(profile: ServerProfile) = mutex.withLock {
        checkSaved(profile)
        store.remove(profile.id)
        detach(profile)
    }

    private suspend fun <T> online(profile: ServerProfile, action: suspend Connection.() -> T): T = mutex.withLock {
        val active = connections.value?.get(profile.id) ?: throw ServerFailure(ServerError.AUTH)
        if (active.session.profile != profile) throw ServerFailure(ServerError.ACCOUNT)
        try {
            active.action()
        } catch (failure: ServerFailure) {
            if (failure.reason == ServerError.AUTH || failure.reason == ServerError.ACCOUNT) {
                connections.update { it?.minus(profile.id) }
            }
            throw failure
        }
    }

    override suspend fun findLocal(kind: MediaKind, query: String) = store.findLocal(kind, query)

    override suspend fun views(profile: ServerProfile) = online(profile) {
        preview = null
        val saved = store.checkpoints(profile.id)
        api.views(session).map { it.copy(resumeOffset = saved[it.id]?.nextOffset) }.also { views = it }
    }

    override suspend fun preview(profile: ServerProfile, view: ServerView, offset: Int) = online(profile) {
        preview = null
        if (views.none { it.id == view.id && it.name == view.name }) stale()
        if (offset > 0) {
            val saved = store.checkpoints(profile.id)[view.id]
            if (saved?.nextOffset == offset) {
                // Offset pagination can shift after a server rescan. Check the boundary before resuming.
                val boundary = api.items(session, view.id, offset - 1)
                if (boundary.items.firstOrNull()?.id != saved.lastRemoteId) stale()
            }
        }
        val page = api.items(session, view.id, offset)
        val rows = store.preview(profile.id, page.items)
        preview = PendingImport(view.id, offset, rows, page.nextOffset?.let { ImportCheckpoint(it, page.items.last().id) })
        ImportPage(rows, page.nextOffset, page.total)
    }

    override suspend fun importItems(profile: ServerProfile, view: ServerView, choices: List<ImportChoice>) =
        online(profile) {
            val pending = preview ?: stale()
            if (pending.viewId != view.id || choices.isEmpty() ||
                choices.any { it.expected?.item != it.item || it.expected !in pending.rows }
            ) stale()
            // Verify the reviewed identities and page boundary before advancing the cursor.
            val fresh = api.items(session, view.id, pending.offset)
            val previous = pending.rows.map { it.item }
            if (fresh.nextOffset != pending.next?.nextOffset || fresh.items.map { it.id } != previous.map { it.id } ||
                choices.any { it.item !in fresh.items }
            ) {
                preview = null
                stale()
            }
            store.apply(profile.id, view.id, choices, pending.next).also { preview = null }
        }

    override suspend fun bindings(profile: ServerProfile) = mutex.withLock {
        checkSaved(profile)
        store.bindings(profile.id)
    }

    override suspend fun unlink(profile: ServerProfile, expected: ServerBinding): Unit = mutex.withLock {
        checkSaved(profile)
        if (expected.profileId != profile.id) stale()
        store.unlink(expected)
        connections.value?.get(profile.id)?.let {
            it.review = null
            it.episodes = null
        }
    }

    private suspend fun Connection.verifyItem(expected: ServerBinding): RemoteItem {
        if (expected.profileId != session.profile.id) stale()
        val remote = api.item(session, expected.remoteId)
        if (remote.kind != expected.ref.kind || remote.id != expected.remoteId || remote.title != expected.remoteTitle) stale()
        val match = store.preview(expected.profileId, listOf(remote)).singleOrNull() ?: stale()
        if (match.match != MatchKind.LINKED || match.candidates.singleOrNull()?.id != expected.ref.id) stale()
        return remote
    }

    private suspend fun Connection.read(expected: ServerBinding): FavoriteReview {
        val remote = verifyItem(expected)
        if (expected !in store.bindings(expected.profileId)) stale()
        val favorite = remote.favorite ?: throw ServerFailure(ServerError.UNSUPPORTED)
        return FavoriteReview(expected, favorite, remote.played, remote.positionTicks)
    }

    override suspend fun compare(profile: ServerProfile, expected: ServerBinding) = online(profile) {
        review = null
        read(expected).also { review = it }
    }

    override suspend fun syncFavorite(profile: ServerProfile, review: FavoriteReview, direction: SyncDirection) =
        online(profile) {
            // Consume consent before any I/O. An interrupted write must be reconciled with a new read.
            if (this.review !== review) stale()
            this.review = null
            val binding = review.binding
            if (read(binding).remoteFavorite != review.remoteFavorite) stale()
            val pull = direction == SyncDirection.PULL
            val target = if (pull) review.remoteFavorite else binding.localFavorite
            if (!pull && target != review.remoteFavorite) {
                api.favorite(session, binding.remoteId, target)
                if (read(binding).remoteFavorite != target) stale()
            }
            store.commitFavorite(binding, target, pull)
        }

    override suspend fun syncPlayed(profile: ServerProfile, review: FavoriteReview, direction: SyncDirection) =
        online(profile) {
            if (this.review !== review) stale()
            this.review = null
            val binding = review.binding
            val pull = direction == SyncDirection.PULL
            if (binding.ref.kind != MediaKind.MOVIE || binding.localPlayed != !pull || review.played != pull) {
                throw ServerFailure(ServerError.UNSUPPORTED)
            }
            // MarkPlayed resets playback position. Never send it if the resume state is unknown or nonzero.
            if (!pull && (profile.kind != ServerKind.JELLYFIN || review.positionTicks != 0L)) {
                throw ServerFailure(ServerError.UNSUPPORTED)
            }
            if (read(binding) != review) stale()
            if (!pull) {
                api.markPlayed(session, binding.remoteId)
                if (read(binding) != review.copy(played = true)) stale()
            }
            store.commitPlayed(binding, pull)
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
        EpisodeReview(expected, offset, page, store.episodeStates(expected)).also { episodes = it }
    }

    override suspend fun importEpisodes(profile: ServerProfile, review: EpisodeReview, selectedIds: Set<String>) =
        online(profile) {
            if (episodes !== review || selectedIds.isEmpty()) stale()
            episodes = null
            val chosen = review.page.items.filter { it.id in selectedIds }
            val existing = review.existing.mapTo(mutableSetOf()) { it.season to it.number }
            if (chosen.size != selectedIds.size || chosen.any { (it.season to it.number) in existing }) stale()
            val current = episodePage(review.binding, review.offset)
            if (current.items.filter { it.id in selectedIds } != chosen) stale()
            store.addEpisodes(review.binding, chosen)
        }

    fun close() {
        connections.value = null
        dispose()
    }
}

fun openServers(store: ServerStore): ManagedServers {
    val client = lazy {
        HttpClient {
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
    }, { if (client.isInitialized()) client.value.close() })
}
