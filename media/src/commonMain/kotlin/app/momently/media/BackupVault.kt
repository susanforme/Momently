package app.momently.media

interface BackupProtection {
    suspend fun encrypt(text: String, password: String): String
    suspend fun decrypt(text: String, password: String): String
    fun encrypted(text: String): Boolean
}

class VaultChanged : IllegalStateException("Backup changed")
class VaultLocked : IllegalStateException("Check the encryption setting and password")
class VaultUnavailable : IllegalStateException("Check secure storage")

enum class VaultTarget { LOCAL, GITHUB, WEBDAV }

// Never include passwords, account information or paths in generated toString output.
class VaultSettings(
    val target: VaultTarget = VaultTarget.LOCAL,
    val location: String = "",
    val username: String = "",
    val token: String = "",
    val encrypted: Boolean = true,
    val password: String = "",
    val artwork: Boolean = false,
)

// An inert description. Displaying it must never open a connection or expose credentials.
open class VaultDestination(val target: VaultTarget, val location: String, val encrypted: Boolean)

data class VaultSchedule(
    val hours: Int = 0, val lastMillis: Long? = null, val failed: Boolean = false,
    /** Present only for explicitly configured local encrypted schedules. Never prunes the version chain. */
    val keepRecent: Int? = null,
    // Reject a stale confirmation even if the replacement has the same time and frequency.
    private val revision: String? = null,
)
data class VaultVersion(val id: String, val millis: Long, val changedBlocks: Int, val artwork: Boolean)
data class VaultConflict(
    val key: String, val title: String, val field: String, val local: String?, val remote: String?,
    val kind: MediaKind? = null,
)
class VaultRecovery(val fields: List<VaultConflict>, val confirm: suspend (keys: Set<String>) -> Unit)
data class VaultChange(val title: String, val field: String, val local: String?, val remote: String?, val incoming: Boolean)
class VaultReview(
    val localChanges: Int,
    val remoteChanges: Int,
    val conflicts: List<VaultConflict>,
    val changes: List<VaultChange> = emptyList(),
    /** Read-only check bound to this exact destination. Null result means the version is unchanged. */
    val refresh: (suspend () -> VaultReview?)? = null,
    val matching: WorkPairPlan<VaultReview>? = null,
    val confirm: suspend (remoteKeys: Set<String>) -> Unit,
)

interface OriginalExchange {
    suspend fun reviewOriginals(settings: VaultSettings): VaultReview
}

interface BackupVault {
    val absoluteDirectories: Boolean
    val rollingArchives: Boolean get() = false
    suspend fun backup(settings: VaultSettings): VaultVersion
    suspend fun history(settings: VaultSettings): List<VaultVersion>
    suspend fun restore(settings: VaultSettings, version: VaultVersion): ImportReview
    suspend fun recover(settings: VaultSettings, version: VaultVersion): VaultRecovery
    suspend fun sync(settings: VaultSettings): VaultReview
    suspend fun sync(settings: VaultSettings, policy: MatchPolicy): VaultReview = sync(settings)
    suspend fun savedDestination(): VaultDestination
    suspend fun syncSaved(destination: VaultDestination): VaultReview
    suspend fun syncSaved(destination: VaultDestination, policy: MatchPolicy): VaultReview = syncSaved(destination)
    suspend fun schedule(settings: VaultSettings, hours: Int)
    suspend fun scheduleLocal(settings: VaultSettings, hours: Int, keepRecent: Int): Unit = throw VaultUnavailable()
    suspend fun updateLocalSchedule(expected: VaultSchedule, hours: Int, keepRecent: Int): Unit = throw VaultUnavailable()
    suspend fun status(): VaultSchedule
    suspend fun runIfDue()
}
