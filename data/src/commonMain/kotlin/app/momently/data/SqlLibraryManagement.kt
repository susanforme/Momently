package app.momently.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.momently.db.MomentlyDatabase
import app.momently.media.LibraryManagement
import app.momently.media.MAX_TAG_LENGTH
import app.momently.media.ManagedEntry
import app.momently.media.MediaKind
import app.momently.media.MediaRef
import app.momently.media.TrashedEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlin.time.Clock

internal fun checkedTag(value: String): String {
    val tag = value.trim()
    require(tag.length in 1..MAX_TAG_LENGTH && tag.none(Char::isISOControl))
    return tag
}

internal class SqlLibraryManagement(private val database: MomentlyDatabase) : LibraryManagement {
    private val queries = database.managementQueries
    private val events = database.eventTrashQueries

    override val trashedEvents = events.removedEvents { kind, owner, id, title, day, stamp, minutes, season, episode, note ->
        TrashedEvent(
            MediaRef(MediaKind.valueOf(kind), owner), id, title, day?.let { LocalDate.parse(it) },
            checkNotNull(stamp), minutes?.toInt(), season?.toInt(), episode?.toInt(), note,
        )
    }.asFlow().mapToList(Dispatchers.IO)

    override val entries = queries.managedEntries().asFlow().mapToList(Dispatchers.IO).map { rows ->
        rows.groupBy { MediaRef(MediaKind.valueOf(it.kind), it.media_id) }.map { (ref, records) ->
            val row = records.first()
            ManagedEntry(
                ref, row.title, row.favorite == 1L, records.mapNotNullTo(linkedSetOf()) { it.tag },
                row.trashed_at, row.events.toInt(),
                listOf(row.detail, row.extra).filter(String::isNotBlank).joinToString(" · "),
            )
        }
    }.flowOn(Dispatchers.IO)

    private suspend fun change(refs: Set<MediaRef>, restoring: Boolean = false, edit: (MediaRef) -> Unit) {
        val selection = refs.toList()
        require(selection.isNotEmpty())
        withContext(Dispatchers.IO) {
            database.transaction {
                for (ref in selection) {
                    check(queries.ownerState(ref.kind.name, ref.id).executeAsOneOrNull() == restoring) {
                        "Selection is no longer current"
                    }
                    edit(ref)
                }
            }
        }
    }

    override suspend fun trash(refs: Set<MediaRef>) {
        val now = Clock.System.now().toEpochMilliseconds()
        change(refs) { queries.trash(it.kind.name, it.id, now) }
    }

    override suspend fun restore(refs: Set<MediaRef>) = change(refs, restoring = true) {
        check(queries.restore(it.kind.name, it.id).value == 1L)
    }

    override suspend fun trashEvent(ref: MediaRef, eventId: String) =
        changeEvent(ref, eventId, Clock.System.now().toEpochMilliseconds())

    override suspend fun restoreEvent(ref: MediaRef, eventId: String) = changeEvent(ref, eventId, null)

    // Changing the timestamp never replays a "completed" action that would reset a newer position.
    private suspend fun changeEvent(ref: MediaRef, eventId: String, stamp: Long?) {
        if (ref.kind == MediaKind.MUSIC && ref.id.startsWith("album:")) {
            // Albums have their own trash state. Check it atomically with ownership and the transition.
            withContext(Dispatchers.IO) {
                val result = events.changeAlbumListenTrash(stamp, eventId, ref.id.removePrefix("album:"))
                check(result.value == 1L) { "Event is no longer current" }
            }
            return
        }
        change(setOf(ref)) {
            val result = when (ref.kind) {
                MediaKind.MOVIE -> events.changeMovieWatchTrash(stamp, eventId, ref.id)
                MediaKind.GAME -> events.changeSessionTrash(stamp, eventId, ref.id)
                MediaKind.SERIES -> events.changeEpisodeWatchTrash(stamp, eventId, ref.id)
                MediaKind.MUSIC -> events.changeListenTrash(stamp, eventId, ref.id)
            }
            check(result.value == 1L) { "Event is no longer current" }
        }
    }

    override suspend fun setFavorite(refs: Set<MediaRef>, favorite: Boolean) = change(refs) { ref ->
        val value = if (favorite) 1L else 0L
        val result = when (ref.kind) {
            MediaKind.MOVIE -> database.libraryQueries.updateFavorite(value, ref.id)
            MediaKind.GAME -> queries.favoriteGame(value, ref.id)
            MediaKind.SERIES -> database.serversQueries.updateSeriesFavorite(value, ref.id)
            MediaKind.MUSIC -> queries.favoriteSong(value, ref.id)
        }
        check(result.value == 1L)
    }

    override suspend fun addTag(refs: Set<MediaRef>, tag: String) {
        val label = checkedTag(tag)
        change(refs) { queries.addTag(it.kind.name, it.id, label) }
    }

    override suspend fun removeTag(refs: Set<MediaRef>, tag: String) {
        val label = checkedTag(tag)
        change(refs) { queries.removeTag(it.kind.name, it.id, label) }
    }
}
