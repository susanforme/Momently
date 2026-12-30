package app.momently.data.servers

import app.momently.media.*
import kotlinx.coroutines.*
import kotlin.uuid.Uuid

internal data class WatchedCandidate(
    val row: ServerBinding,
    val direction: SyncDirection,
    val movie: RemoteItem? = null,
    val link: WatchedLink? = null,
    val episode: RemoteEpisode? = null,
    val offset: Int = 0,
) {
    val suggestion = WatchedSuggestion(
        Uuid.random().toString(),
        if (episode == null) row.title else "${row.title} · S${episode.season}E${episode.number} · ${episode.title}",
        direction,
    )
}

// The connection retains only a nonce. Closing the preview releases its private snapshots.
internal class PendingWatched(val candidates: List<WatchedCandidate>, excluded: Map<WatchedExclusion, Int>) :
    WatchedPreview(candidates.map { it.suggestion }, excluded) {
    val token = Uuid.random().toString()
    override var verifiedCount: Int = 0
        private set

    fun recordVerified() { verifiedCount++ }
}

private class Coverage {
    val counts = mutableMapOf<WatchedExclusion, Int>()

    fun omit(reason: WatchedExclusion, count: Int = 1) {
        counts[reason] = counts.getOrElse(reason) { 0 } + count
    }

    fun omit(failure: ServerFailure, count: Int = 1) = omit(when (failure.reason) {
        ServerError.ITEM_UNAVAILABLE -> WatchedExclusion.UNAVAILABLE
        ServerError.FORBIDDEN -> WatchedExclusion.DENIED
        ServerError.UNSUPPORTED -> WatchedExclusion.UNSUPPORTED
        ServerError.STALE -> WatchedExclusion.CHANGED
        else -> throw failure
    }, count)

    fun direction(local: Boolean?, remote: Boolean?, position: Long?): SyncDirection? {
        val direction = watchedDirection(local, remote, position)
        if (direction == null) {
            when {
                local == null || remote == null -> omit(WatchedExclusion.UNKNOWN)
                local == remote -> Unit
                position == null -> omit(WatchedExclusion.UNKNOWN)
                else -> omit(WatchedExclusion.IN_PROGRESS)
            }
        }
        return direction
    }
}

/** Build suggestions without a write lease. Only a one-shot, explicit selection may acquire one. */
internal class WatchedSync(
    private val store: ServerStore,
    private val movie: suspend (ServerBinding) -> RemoteItem,
    private val page: suspend (ServerBinding, Int) -> EpisodePage,
    private val mark: suspend (String) -> Unit,
) {
    suspend fun preview(profile: ServerProfile): PendingWatched {
        val entries = mutableListOf<WatchedCandidate>()
        val coverage = Coverage()
        for (row in store.bindings(profile.id)) {
            currentCoroutineContext().ensureActive()
            try {
                when (row.ref.kind) {
                    MediaKind.MOVIE -> {
                        val remote = movie(row)
                        val direction = coverage.direction(row.localPlayed, remote.played, remote.positionTicks) ?: continue
                        entries += WatchedCandidate(row, direction, movie = remote)
                    }
                    MediaKind.SERIES -> entries += episodes(row, coverage)
                    else -> continue
                }
            } catch (failure: ServerFailure) {
                coverage.omit(failure)
            }
        }
        return PendingWatched(entries, coverage.counts.toMap())
    }

    private suspend fun episodes(row: ServerBinding, coverage: Coverage): List<WatchedCandidate> {
        val remaining = store.watchedLinks(row).associateBy { it.remoteId }.toMutableMap()
        val entries = mutableListOf<WatchedCandidate>()
        var offset = 0
        while (remaining.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            val batch = try {
                page(row, offset)
            } catch (failure: ServerFailure) {
                coverage.omit(failure, remaining.size)
                return entries
            }
            for (episode in batch.items) {
                val link = remaining.remove(episode.id) ?: continue
                val local = link.local
                if (episode.season != local.season || episode.number != local.number || episode.title != link.title) {
                    coverage.omit(WatchedExclusion.CHANGED)
                    continue
                }
                val direction = coverage.direction(local.watched, episode.played, episode.positionTicks) ?: continue
                entries += WatchedCandidate(row, direction, link = link, episode = episode, offset = offset)
            }
            val next = batch.nextOffset ?: break
            if (next <= offset) throw ServerFailure(ServerError.RESPONSE)
            offset = next
        }
        // Incomplete or shifted pages do not prove that any linked episode was deleted.
        if (remaining.isNotEmpty()) coverage.omit(WatchedExclusion.UNMATCHED, remaining.size)
        return entries
    }

    suspend fun confirm(profile: ServerProfile, preview: PendingWatched, selected: Set<String>): WatchedResult {
        val entries = preview.candidates.filter { it.suggestion.id in selected }
        if (entries.size != selected.size) throw ServerFailure(ServerError.STALE)
        if (entries.isEmpty()) return WatchedResult(0, preview.candidates.size)
        val lease = store.claimReview(profile.id, nowMillis()) ?: throw ServerFailure(ServerError.BUSY)
        var checked = 0
        var applied = 0
        var outcome = SyncOutcome.FAILED
        try {
            for (entry in entries) {
                currentCoroutineContext().ensureActive()
                checked++
                if (apply(lease, entry)) {
                    applied++
                    preview.recordVerified()
                }
            }
            outcome = SyncOutcome.SUCCESS
            return WatchedResult(applied, preview.candidates.size - applied)
        } finally {
            // Partial batches have no retry cursor. Rebuild suggestions before another attempt.
            withContext(NonCancellable) {
                store.finish(lease, SyncReport(nowMillis(), outcome, checked, 0, 0, applied))
            }
        }
    }

    private suspend fun apply(lease: SyncLease, entry: WatchedCandidate): Boolean {
        val row = entry.row
        val link = entry.link
        suspend fun currentEpisode() = page(row, entry.offset).items.singleOrNull { it.id == link?.remoteId }
        try {
            if (link == null) {
                if (movie(row) != entry.movie) return false
            } else if (currentEpisode() != entry.episode) return false
            currentCoroutineContext().ensureActive()
            if (entry.direction == SyncDirection.PULL) {
                store.adoptWatched(lease, row, link, nowMillis())
                return true
            }
            store.verifyWatched(lease, row, nowMillis(), link)
        } catch (failure: ServerFailure) {
            if (failure.skippable()) return false
            throw failure
        }
        // A stale response from mark itself may follow a successful POST.
        try {
            mark(link?.remoteId ?: row.remoteId)
        } catch (failure: ServerFailure) {
            if (failure.reason == ServerError.UNSUPPORTED || failure.reason == ServerError.FORBIDDEN) return false
            throw failure
        }
        // Never report an uncertain POST as skipped or automatically retry it.
        if (link == null) {
            if (movie(row) != entry.movie?.copy(played = true)) throw ServerFailure(ServerError.STALE)
            store.commitPlayed(row, pull = false)
        } else if (currentEpisode() != entry.episode?.copy(played = true)) {
            throw ServerFailure(ServerError.STALE)
        }
        return true
    }

    private fun ServerFailure.skippable() = reason == ServerError.STALE ||
        reason == ServerError.ITEM_UNAVAILABLE ||
        reason == ServerError.UNSUPPORTED || reason == ServerError.FORBIDDEN
}
