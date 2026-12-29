package app.momently.data.servers

import app.momently.media.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlin.time.Clock

internal fun nowMillis() = Clock.System.now().toEpochMilliseconds()

// Bound simultaneous network requests even when many accounts are due after a long sleep.
internal suspend fun List<ServerProfile>.forEachAccount(action: suspend (ServerProfile) -> Unit) = coroutineScope {
    val permits = Semaphore(3)
    for (profile in this@forEachAccount) launch { permits.withPermit { action(profile) } }
}

/** Shares the SQLite lease and checkpoint between the UI and independent OS workers. */
internal class SyncRunner(
    private val store: ServerStore,
    private val connect: suspend (ServerProfile) -> Unit,
    private val fetch: suspend (ServerProfile, String) -> RemoteItem,
    private val watched: WatchedSync,
) {
    val progress = MutableStateFlow<Map<String, SyncProgress>>(emptyMap())

    suspend fun run(profile: ServerProfile, manual: Boolean): SyncReport {
        val id = profile.id
        val lease = store.claim(id, nowMillis(), manual) ?: throw ServerFailure(ServerError.BUSY)
        var state = SyncProgress(0, 0, 0, 0)
        fun publish() = progress.update { it + (id to state) }
        var outcome = SyncOutcome.FAILED
        val report: SyncReport
        try {
            publish()
            connect(profile)
            val syncWatched = store.status(id).options.syncWatched
            val rows = store.bindings(id).filter { it.cursorKey() > lease.cursor.orEmpty() }
                .sortedBy { it.cursorKey() }
            state = state.copy(total = rows.size)
            publish()
            for (row in rows) {
                currentCoroutineContext().ensureActive()
                val remote = try {
                    fetch(profile, row.remoteId)
                } catch (failure: ServerFailure) {
                    if (failure.reason !in setOf(ServerError.STALE, ServerError.UNSUPPORTED)) throw failure
                    null
                }
                val snapshot = if (syncWatched && remote != null) {
                    watched.merge(profile, lease, row, remote) {
                        state = state.copy(watched = state.watched + 1)
                        publish()
                    }
                } else WatchSnapshot(row, remote)
                val change = store.refresh(lease, snapshot.binding, snapshot.remote, nowMillis())
                state = SyncProgress(
                    state.checked + 1, rows.size,
                    state.pulled + if (change == SyncChange.PULLED) 1 else 0,
                    state.conflicts + if (change == SyncChange.CONFLICT) 1 else 0,
                    state.watched,
                )
                publish()
            }
            outcome = SyncOutcome.SUCCESS
        } catch (cancelled: CancellationException) {
            outcome = SyncOutcome.PAUSED
            throw cancelled
        } catch (failure: ServerFailure) {
            outcome = when (failure.reason) {
                ServerError.AUTH, ServerError.ACCOUNT -> SyncOutcome.AUTH
                ServerError.VAULT -> SyncOutcome.VAULT
                ServerError.OFFLINE -> SyncOutcome.RETRY
                else -> SyncOutcome.FAILED
            }
        } finally {
            report = SyncReport(nowMillis(), outcome, state.checked, state.pulled, state.conflicts, state.watched)
            try {
                withContext(NonCancellable) { store.finish(lease, report) }
            } finally {
                progress.update { it - id }
            }
        }
        return report
    }

    suspend fun due(): Boolean {
        val scheduled = store.profiles.first().map { it to store.status(it.id) }
            .filter { it.second.options.intervalMinutes > 0 }
        scheduled.filter { it.second.nextAt <= nowMillis() }.sortedBy { it.second.nextAt }
            .map { it.first }.forEachAccount { profile ->
                try {
                    run(profile, manual = false)
                } catch (_: ServerFailure) {
                    // A second process claimed the lease, or the account changed during this pass.
                }
            }
        return scheduled.isNotEmpty()
    }
}

/** The caller owns the library and propagates platform expiration through coroutine cancellation. */
suspend fun runServerWorker(library: MediaLibrary, vault: TokenVault): Boolean {
    val servers = openServers(library.servers, vault)
    return try { servers.runDue() } finally { servers.close() }
}
