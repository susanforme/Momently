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

/** A newly published local backup location. It uses the source password, with a fresh key. */
data class RetentionArchive(val location: String, val versions: Int)

/** Neither action changes the source backup. Only encrypted sources can be archived. */
class RetentionReview(
    val versions: List<RetainedVersion>,
    val archive: (suspend () -> RetentionArchive)? = null,
    val save: suspend () -> Unit,
)

interface VaultRetention {
    /** Local aliases only. Listing does not unlock or validate backup contents. */
    suspend fun localArchives(): List<String>

    suspend fun openRetention(settings: VaultSettings, history: List<VaultVersion>): RetentionEditor

    suspend fun previewRetention(
        settings: VaultSettings, keepRecent: Int, pinned: Set<String> = emptySet(),
    ): List<RetainedVersion>
}
