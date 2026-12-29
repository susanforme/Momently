package app.momently.data.servers

import app.momently.media.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class WatchSnapshot(val binding: ServerBinding, val remote: RemoteItem?)

/** Automatic checks only promote a confirmed unwatched value. They never send a reset. */
internal class WatchedSync(
    private val store: ServerStore,
    private val movie: suspend (ServerProfile, ServerBinding) -> RemoteItem,
    private val page: suspend (ServerProfile, ServerBinding, Int) -> EpisodePage,
    private val mark: suspend (ServerProfile, SyncLease, ServerBinding, WatchedLink?) -> Unit,
) {
    suspend fun merge(
        profile: ServerProfile, lease: SyncLease, row: ServerBinding, remote: RemoteItem, changed: () -> Unit,
    ): WatchSnapshot {
        val original = WatchSnapshot(row, remote)
        // Let the snapshot transaction handle missing, renamed and conflicting identities.
        if (remote.id != row.remoteId || remote.title != row.remoteTitle || remote.kind != row.ref.kind) return original
        try {
            store.verifyBinding(row, remote)
        } catch (failure: ServerFailure) {
            if (failure.reason == ServerError.STALE) return original
            throw failure
        }
        if (row.ref.kind == MediaKind.SERIES) {
            mergeEpisodes(profile, lease, row, changed)
            return original
        }
        if (row.ref.kind != MediaKind.MOVIE) return original
        val direction = watchedDirection(row.localPlayed, remote.played, remote.positionTicks) ?: return original
        // Recheck after network I/O so a new resume point or a changed identity prevents a write.
        if (movie(profile, row) != remote) throw ServerFailure(ServerError.STALE)
        val updated = when (direction) {
            SyncDirection.PULL -> {
                store.adoptWatched(lease, row, null, nowMillis())
                WatchSnapshot(row.copy(localPlayed = true), remote)
            }
            SyncDirection.PUSH -> {
                if (!send(profile, lease, row, null)) return original
                val fresh = movie(profile, row)
                if (fresh != remote.copy(played = true)) throw ServerFailure(ServerError.STALE)
                WatchSnapshot(row, fresh)
            }
        }
        changed()
        return updated
    }

    private suspend fun mergeEpisodes(
        profile: ServerProfile, lease: SyncLease, row: ServerBinding, changed: () -> Unit,
    ) {
        val remaining = store.watchedLinks(row).associateBy { it.remoteId }.toMutableMap()
        var offset = 0
        while (remaining.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            store.verifyWatched(lease, row, nowMillis())
            val batch = page(profile, row, offset)
            for (episode in batch.items) {
                val link = remaining.remove(episode.id) ?: continue
                val local = link.local
                if (episode.season != local.season || episode.number != local.number || episode.title != link.title) continue
                val direction = watchedDirection(local.watched, episode.played, episode.positionTicks) ?: continue
                suspend fun current() = page(profile, row, offset).items.singleOrNull { it.id == link.remoteId }
                if (current() != episode) continue
                when (direction) {
                    SyncDirection.PULL -> store.adoptWatched(lease, row, link, nowMillis())
                    SyncDirection.PUSH -> {
                        if (!send(profile, lease, row, link)) continue
                        if (current() != episode.copy(played = true)) throw ServerFailure(ServerError.STALE)
                    }
                }
                changed()
            }
            val next = batch.nextOffset ?: break
            if (next <= offset) throw ServerFailure(ServerError.RESPONSE)
            offset = next
        }
    }

    private suspend fun send(
        profile: ServerProfile, lease: SyncLease, row: ServerBinding, link: WatchedLink?,
    ): Boolean = try {
        mark(profile, lease, row, link)
        true
    } catch (failure: ServerFailure) {
        // Shared sessions and restricted accounts cannot be marked safely. Keep local history.
        if (failure.reason != ServerError.UNSUPPORTED && failure.reason != ServerError.FORBIDDEN) throw failure
        false
    }
}
