package app.momently.media

import kotlinx.coroutines.flow.Flow

enum class MediaKind { MOVIE, GAME, SERIES, MUSIC }

data class MediaHit(
    val kind: MediaKind, val id: String, val title: String, val subtitle: String,
    val rating: Int? = null, val favorite: Boolean = false,
)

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

    val searchTags: Flow<List<String>>

    /** Blank text browses filtered items, or returns nothing when no filters are set. */
    fun search(term: String, filter: SearchFilter = SearchFilter()): Flow<List<MediaHit>>
    fun close()
}
