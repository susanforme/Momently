package app.momently.media

import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDate

const val MAX_TAG_LENGTH = 64

/** A lightweight local projection including recoverable items and their original tag assignments. */
data class ManagedEntry(
    val ref: MediaRef,
    val title: String,
    val favorite: Boolean,
    val tags: Set<String>,
    val trashedAt: Long? = null,
    val events: Int = 0,
    val detail: String = "",
) {
    val trashed: Boolean get() = trashedAt != null
}

data class TrashedEvent(
    val ref: MediaRef,
    val eventId: String,
    val title: String,
    val date: LocalDate?,
    val trashedAt: Long,
    val minutes: Int? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val note: String = "",
)

/** Batches are atomic. Restore requires trashed entries; all other operations require live entries. */
interface LibraryManagement {
    val entries: Flow<List<ManagedEntry>>
    val trashedEvents: Flow<List<TrashedEvent>>
    suspend fun trashEvent(ref: MediaRef, eventId: String)
    suspend fun restoreEvent(ref: MediaRef, eventId: String)
    suspend fun trash(refs: Set<MediaRef>)
    suspend fun restore(refs: Set<MediaRef>)
    suspend fun setFavorite(refs: Set<MediaRef>, favorite: Boolean)
    suspend fun addTag(refs: Set<MediaRef>, tag: String)
    suspend fun removeTag(refs: Set<MediaRef>, tag: String)
}
