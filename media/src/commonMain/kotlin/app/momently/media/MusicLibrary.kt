package app.momently.media

import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDate

data class SongDraft(
    val title: String,
    val artist: String,
    val album: String = "",
    val track: Int? = null,
    val rating: Int? = null,
    val favorite: Boolean = false,
    val note: String = "",
)

data class Listen(val id: String, val date: LocalDate, val note: String)

data class Song(
    val id: String,
    val details: SongDraft,
    val listens: List<Listen>,
    val artistId: String,
    val albumId: String?,
) {
    fun matches(query: String): Boolean {
        val term = query.trim()
        return with(details) {
            title.contains(term, true) || artist.contains(term, true) ||
                album.contains(term, true) || note.contains(term, true)
        } || listens.any { it.note.contains(term, true) }
    }
}

interface MusicLibrary {
    val songs: Flow<List<Song>>
    suspend fun addSong(song: SongDraft): String
    suspend fun editSong(songId: String, song: SongDraft)
    suspend fun logListen(songId: String, date: LocalDate, note: String)
    suspend fun editListen(listenId: String, date: LocalDate, note: String)
}
