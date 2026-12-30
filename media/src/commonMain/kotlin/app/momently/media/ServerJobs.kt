package app.momently.media

import kotlinx.coroutines.flow.Flow

data class SyncOptions(
    val remember: Boolean = false,
    val intervalMinutes: Int = 0,
) {
    init {
        require(intervalMinutes in listOf(0, 15, 60, 360, 1440))
        require(intervalMinutes == 0 || remember)
    }
}

enum class SyncOutcome { SUCCESS, RETRY, AUTH, VAULT, PAUSED, FAILED }

data class SyncReport(
    val at: Long,
    val outcome: SyncOutcome,
    val checked: Int,
    val pulled: Int,
    val conflicts: Int,
    val watched: Int = 0,
)

data class SyncStatus(
    val options: SyncOptions = SyncOptions(),
    val nextAt: Long = 0,
    val history: List<SyncReport> = emptyList(),
    val unresolved: Long = 0,
)

data class SyncProgress(val checked: Int, val total: Int, val pulled: Int, val conflicts: Int, val watched: Int = 0)

data class WatchedSuggestion(val id: String, val title: String, val direction: SyncDirection)
enum class WatchedExclusion { UNAVAILABLE, DENIED, UNSUPPORTED, CHANGED, UNMATCHED, UNKNOWN, IN_PROGRESS }

open class WatchedPreview(
    val items: List<WatchedSuggestion>,
    val excluded: Map<WatchedExclusion, Int> = emptyMap(),
) {
    /** One-shot receipts count only committed local changes or successful server readbacks. */
    open val verifiedCount: Int get() = 0
}

data class WatchedResult(val applied: Int, val skipped: Int)

interface SyncControls {
    suspend fun previewWatched(profile: ServerProfile): WatchedPreview = throw ServerFailure(ServerError.UNSUPPORTED)
    suspend fun confirmWatched(
        profile: ServerProfile, preview: WatchedPreview, selectedIds: Set<String>,
    ): WatchedResult = throw ServerFailure(ServerError.UNSUPPORTED)
    suspend fun status(profile: ServerProfile): SyncStatus
    suspend fun configure(profile: ServerProfile, options: SyncOptions)
    suspend fun runSync(profile: ServerProfile): SyncReport
    val progress: Flow<Map<String, SyncProgress>>
}

data class SyncLease(val profileId: String, val id: String, val cursor: String? = null, val review: Boolean = false)
enum class SyncChange { SAME, CONFLICT }

interface SyncStore {
    suspend fun status(profileId: String): SyncStatus
    suspend fun configure(profileId: String, options: SyncOptions)
    suspend fun claim(profileId: String, now: Long, manual: Boolean): SyncLease?
    suspend fun refresh(lease: SyncLease, expected: ServerBinding, fresh: RemoteItem?, now: Long): SyncChange
    suspend fun finish(lease: SyncLease, report: SyncReport)
}

fun ServerBinding.cursorKey() = ref.kind.name + ":" + remoteId

// An explicit watched mark wins. Never reset an in-progress or unknown remote resume point.
fun watchedDirection(local: Boolean?, remote: Boolean?, remotePositionTicks: Long?): SyncDirection? = when {
    local == false && remote == true -> SyncDirection.PULL
    local == true && remote == false && remotePositionTicks == 0L -> SyncDirection.PUSH
    else -> null
}
