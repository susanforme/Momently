package app.momently.media

/** Reasons for retaining a version can overlap. This type grants no action on the store. */
data class RetainedVersion(
    val version: VaultVersion,
    val recent: Boolean,
    val pinned: Boolean,
    val referencedByChild: Boolean,
)

/** Explicit read-only audit of the backup head. No setting or pin is persisted. */
interface VaultRetention {
    suspend fun previewRetention(
        settings: VaultSettings, keepRecent: Int, pinned: Set<String> = emptySet(),
    ): List<RetainedVersion>
}
