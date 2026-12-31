package app.momently.media

const val MAX_BACKUP_BYTES = 16 * 1024 * 1024

data class BackupSummary(
    val movies: Int,
    val games: Int,
    val series: Int,
    val songs: Int,
    val events: Int,
    val canRestore: Boolean,
    val originals: Int = 0,
    val sources: Int = 0,
    val uncheckedOriginals: Boolean = false,
    val artists: Int = 0,
    val albums: Int = 0,
    val omitted: Int = 0,
)

class OriginalUnavailableException(val ref: MediaRef, val role: ArtworkRole) :
    IllegalStateException("An imported original is unavailable")

class LibraryNotEmptyException : IllegalStateException("Restore requires an empty library")

class ImportChangedException : IllegalStateException("Import selection changed")

enum class ImportConflict { ENTRY, CHILD, MUSIC_IDENTITY }

data class ImportEntry(
    val ref: MediaRef,
    val title: String,
    val detail: String,
    val trashed: Boolean,
    val conflict: ImportConflict?,
)

/** Candidate matches require an affirmative choice. Keys are incoming refs, values are local refs. */
class WorkPairPlan<T>(
    val pairs: List<WorkPair>,
    private val compare: suspend (Map<MediaRef, MediaRef>) -> T,
) {
    private val allowed = pairs.map {
        MediaRef(it.second.kind, it.second.id) to MediaRef(it.first.kind, it.first.id)
    }.toSet()

    suspend fun review(matches: Map<MediaRef, MediaRef>): T {
        val chosen = matches.toMap()
        require(chosen.values.toSet().size == chosen.size && chosen.all { it.toPair() in allowed })
        return compare(chosen)
    }
}

typealias FileMergePlan = WorkPairPlan<FileMergeReview>

/** Each conflict needs a decision. True accepts the file value, false preserves the local value. */
class FileMergeReview(
    val changes: List<VaultChange>,
    val conflicts: List<VaultConflict>,
    val confirm: suspend (Map<String, Boolean>) -> BackupSummary,
)

/** A non-null skipped count denotes an append plan. Its action owns the exact contents reviewed. */
class ImportReview(
    val summary: BackupSummary,
    val skipped: Int? = null,
    val entries: List<ImportEntry> = emptyList(),
    val select: (suspend (Set<MediaRef>) -> ImportReview)? = null,
    val merge: (suspend (MatchPolicy) -> FileMergePlan)? = null,
    val confirm: suspend () -> BackupSummary,
)

/** A user-initiated snapshot. Preview is read-only and restore rechecks the target inside its transaction. */
interface LibraryBackup {
    val protection: BackupProtection? get() = null
    val vault: BackupVault? get() = null
    suspend fun applyMerged(expected: String, merged: String): Unit = throw UnsupportedOperationException()
    suspend fun exportEntries(): List<ManagedEntry> = emptyList()
    suspend fun exportSelection(refs: Set<MediaRef>, includeArtwork: Boolean): String =
        throw UnsupportedOperationException()
    suspend fun exportSpreadsheetRows(): List<SpreadsheetRow> = exportEntries().filterNot { it.trashed }.map {
        SpreadsheetRow(it.ref.kind, it.title, it.favorite, it.events.toLong(), it.tags.toList())
    }
    suspend fun exportCsv(): String
    suspend fun exportJson(includeArtwork: Boolean = false): String
    suspend fun preview(json: String): BackupSummary
    suspend fun review(json: String): ImportReview = ImportReview(preview(json)) { restore(json) }
    suspend fun restore(json: String): BackupSummary
}
