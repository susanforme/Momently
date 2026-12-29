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
    val genre: String = "",
    val disc: Int? = null,
    val collaborators: List<String> = emptyList(),
)

const val MAX_MUSIC_CREDITS = 32
const val MAX_MUSIC_LABEL = 256

/** A guest credit never changes the album's primary artist. Punctuation belongs to the name. */
fun validMusicDetails(artist: String, album: String, genre: String, disc: Int?, collaborators: List<String>): Boolean {
    fun validLabel(text: String) = text.length <= MAX_MUSIC_LABEL && text == text.trim() &&
        text.none { it.isISOControl() || it == '\u2028' || it == '\u2029' }
    return (disc == null || disc > 0 && album.isNotBlank()) && validLabel(genre) &&
        collaborators.size <= MAX_MUSIC_CREDITS && collaborators.distinct().size == collaborators.size &&
        collaborators.all { it.isNotEmpty() && it != artist.trim() && validLabel(it) }
}

data class Listen(val id: String, val date: LocalDate, val note: String)

data class Song(
    val id: String,
    val details: SongDraft,
    val listens: List<Listen>,
    val artistId: String,
    val albumId: String?,
    val collaboratorIds: List<String> = emptyList(),
) {
    fun matches(query: String): Boolean {
        val term = query.trim()
        return with(details) {
            title.contains(term, true) || artist.contains(term, true) ||
                album.contains(term, true) || note.contains(term, true) || genre.contains(term, true) ||
                collaborators.any { it.contains(term, true) }
        } || listens.any { it.note.contains(term, true) }
    }
}

interface MusicLibrary {
    val songs: Flow<List<Song>>
    suspend fun addSong(song: SongDraft, source: MetadataCandidate? = null): String
    suspend fun editSong(songId: String, song: SongDraft)
    suspend fun logListen(songId: String, date: LocalDate, note: String)
    suspend fun editListen(listenId: String, date: LocalDate, note: String)
}
