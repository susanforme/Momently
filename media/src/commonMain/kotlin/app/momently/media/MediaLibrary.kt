package app.momently.media

import kotlinx.coroutines.flow.Flow

enum class MediaKind { MOVIE, GAME, SERIES, MUSIC }

data class MediaHit(val kind: MediaKind, val id: String, val title: String, val subtitle: String)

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

    /** Local, literal substring search. Blank input returns no results. */
    fun search(term: String): Flow<List<MediaHit>>
    fun close()
}
