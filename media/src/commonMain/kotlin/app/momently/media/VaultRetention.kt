package app.momently.media

/** Reasons for retaining a version can overlap. This type grants no action on the store. */
data class RetainedVersion(
    val version: VaultVersion,
    val recent: Boolean,
    val pinned: Boolean,
    val referencedByChild: Boolean,
)

/** The device policy is scoped to this destination. A preview does not change it. */
class RetentionEditor(
    val keepRecent: Int,
    val pinned: Set<String>,
    val preview: suspend (keepRecent: Int, pinned: Set<String>) -> RetentionReview,
)

/** Save only the audited selection on this device. No authority to modify backup files. */
class RetentionReview(
    val versions: List<RetainedVersion>,
    val save: suspend () -> Unit,
)

interface VaultRetention {
    suspend fun openRetention(settings: VaultSettings, history: List<VaultVersion>): RetentionEditor

    suspend fun previewRetention(
        settings: VaultSettings, keepRecent: Int, pinned: Set<String> = emptySet(),
    ): List<RetainedVersion>
}
