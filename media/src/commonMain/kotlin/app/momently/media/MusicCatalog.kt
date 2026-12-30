package app.momently.media

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.datetime.LocalDate

/** An avatar references the ARTIST image of a recording. No image path is stored here. */
data class MusicArtist(
    val id: String, val name: String,
    val aliases: List<String> = emptyList(), val bio: String = "",
    val avatar: String? = null, val source: String = "", val independent: Boolean = true,
)

data class MusicAlbum(
    val id: String, val title: String, val artistId: String, val artist: String,
    val edition: String = "", val rating: Int? = null, val favorite: Boolean = false,
    val review: String = "", val listens: List<Listen> = emptyList(),
    val trashed: Boolean = false, val removedListens: List<Listen> = emptyList(),
    val independent: Boolean = true,
)

data class AlbumDraft(
    val title: String, val artistId: String, val edition: String = "",
    val rating: Int? = null, val favorite: Boolean = false, val review: String = "",
)

data class ArtistDraft(
    val name: String, val aliases: List<String> = emptyList(), val bio: String = "",
    val avatar: String? = null, val source: String = "",
)

/** Empty selections use names only when the local identity is unambiguous. */
data class RecordingSelection(
    val artistId: String? = null, val albumId: String? = null,
    val guests: Map<String, String> = emptyMap(),
)

interface MusicCatalog {
    val artists: Flow<List<MusicArtist>> get() = flowOf(emptyList())
    val albums: Flow<List<MusicAlbum>> get() = flowOf(emptyList())
    suspend fun saveArtist(id: String?, draft: ArtistDraft): String = error("Artist editing unavailable")
    suspend fun saveAlbum(id: String?, draft: AlbumDraft): String = error("Album editing unavailable")
    suspend fun setAlbumTrashed(id: String, trashed: Boolean): Unit = error("Album editing unavailable")
    suspend fun saveAlbumListen(albumId: String, id: String?, date: LocalDate, note: String): String =
        error("Album listening unavailable")
    suspend fun setAlbumListenTrashed(id: String, trashed: Boolean): Unit = error("Album listening unavailable")
}
