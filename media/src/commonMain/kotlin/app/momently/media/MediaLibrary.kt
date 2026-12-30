package app.momently.media

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class MediaKind { MOVIE, GAME, SERIES, MUSIC }

data class GameSearchSummary(val platforms: List<String>, val minutes: Long?)

data class MediaHit(
    val kind: MediaKind, val id: String, val title: String, val subtitle: String,
    val rating: Int? = null, val favorite: Boolean = false,
    val lastActivity: kotlinx.datetime.LocalDate? = null,
    val watchedEpisodes: Long? = null,
    val releaseYear: Int? = null,
    val play: GameSearchSummary? = null,
    /** Optional artwork owner; navigation, filters and pagination always use the hit's own identity. */
    val artworkRef: MediaRef? = null,
)

/** Matches SQLite ORDER BY title COLLATE NOCASE, kind, id, including non-BMP titles. */
fun MediaHit.compareSearchOrder(other: MediaHit): Int {
    fun String.compareBytes(value: String, fold: Boolean = false): Int {
        val a = encodeToByteArray()
        val b = value.encodeToByteArray()
        fun Byte.key(): Int {
            val byte = toInt() and 255
            return if (fold && byte in 65..90) byte + 32 else byte
        }
        for (i in 0 until minOf(a.size, b.size)) {
            val delta = a[i].key() - b[i].key()
            if (delta != 0) return delta
        }
        return a.size.compareTo(b.size)
    }
    val byTitle = title.compareBytes(other.title, fold = true)
    if (byTitle != 0) return byTitle
    val byKind = kind.name.compareTo(other.kind.name)
    return if (byKind != 0) byKind else id.compareBytes(other.id)
}

/** A consistent page of the sorted matches. No separate count query is needed. */
data class SearchPage(val hits: List<MediaHit>, val hasMore: Boolean)

/** All collections share the same local database and connection lifetime. */
interface MediaLibrary {
    val management: LibraryManagement
    val servers: ServerStore
    val backup: LibraryBackup
    val enrichment: EnrichmentStore
    val movies: MovieLibrary
    val games: GameLibrary
    val series: SeriesLibrary
    val music: MusicLibrary

    val searchHistory: SearchHistoryStore
    val searchTags: Flow<List<String>>

    /** Blank text browses filtered items, or returns nothing when no filters are set. */
    fun search(term: String, filter: SearchFilter = SearchFilter()): Flow<List<MediaHit>>

    /** Observe at most [limit] matching items. Increase the limit to reveal more. */
    fun searchPage(term: String, filter: SearchFilter, limit: Int): Flow<SearchPage>

    /** Strict keyset boundary. A removed cursor is still valid via its title, kind and ID. */
    fun searchAfter(term: String, filter: SearchFilter, limit: Int, after: MediaHit?): Flow<SearchPage> {
        require(limit > 0)
        if (after == null) return searchPage(term, filter, limit)
        return search(term, filter).map { results ->
            val cursor = results.binarySearch { it.compareSearchOrder(after) }
            val start = if (cursor < 0) cursor.inv() else cursor + 1
            val count = minOf(limit, results.size - start)
            SearchPage(results.subList(start, start + count), results.size - start > limit)
        }
    }

    /** Invalidate the derived local search cache after replacing an entire library. */
    fun rebuildSearchIndex() {}
    fun close()
}
