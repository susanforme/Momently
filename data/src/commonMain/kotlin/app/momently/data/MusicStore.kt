package app.momently.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.momently.db.MomentlyDatabase
import app.momently.media.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlin.uuid.Uuid

internal class SqlMusicLibrary(db: MomentlyDatabase) : MusicLibrary {
    private val queries = db.musicQueries

    override val songs = queries.allSongs().asFlow().mapToList(Dispatchers.IO).map { rows ->
        rows.groupBy { it.songId }.values.map { group ->
            val row = group.first()
            Song(
                row.songId,
                SongDraft(
                    row.title, row.artist, row.album.orEmpty(), row.position?.toInt(),
                    row.rating?.toInt(), row.favorite == 1L, row.note,
                ),
                group.mapNotNull { event ->
                    event.listenId?.let {
                        Listen(it, LocalDate.parse(requireNotNull(event.listened_on)), event.listenNote.orEmpty())
                    }
                },
                artistId = row.artistId,
                albumId = row.albumId,
            )
        }
    }.flowOn(Dispatchers.IO)

    override suspend fun addSong(song: SongDraft): String = save(null, song)

    override suspend fun editSong(songId: String, song: SongDraft) {
        save(songId, song)
    }

    private suspend fun save(existing: String?, draft: SongDraft): String = withContext(Dispatchers.IO) {
        val title = draft.title.trim()
        val artist = draft.artist.trim()
        val album = draft.album.trim()
        require(title.isNotEmpty() && artist.isNotEmpty())
        draft.track?.let { require(album.isNotEmpty() && it > 0) }
        validateRating(draft.rating)
        val id = existing ?: Uuid.random().toString()
        queries.transaction {
            val artistId = queries.artistByName(artist).executeAsOneOrNull()
                ?: Uuid.random().toString().also { queries.insertArtist(it, artist) }
            if (existing == null) {
                queries.insertSong(id, artistId, title)
            } else {
                check(queries.editSong(artistId, title, id).value == 1L)
                queries.removeTrack(id)
            }
            if (album.isNotEmpty()) {
                val albumId = queries.albumByName(artistId, album).executeAsOneOrNull()
                    ?: Uuid.random().toString().also { queries.insertAlbum(it, artistId, album) }
                queries.insertTrack(id, albumId, draft.track?.toLong())
            }
            queries.saveRecord(id, draft.rating?.toLong(), if (draft.favorite) 1L else 0L, draft.note.trim())
        }
        id
    }

    override suspend fun editListen(listenId: String, date: LocalDate, note: String) = withContext(Dispatchers.IO) {
        require(isValidEventDate(date))
        queries.transaction {
            val count = queries.updateListen(date.toString(), note.trim(), listenId).value
            check(count == 1L) { "Listening event no longer exists" }
        }
    }

    override suspend fun logListen(songId: String, date: LocalDate, note: String) = withContext(Dispatchers.IO) {
        require(isValidEventDate(date))
        queries.transaction {
            queries.insertListen(Uuid.random().toString(), songId, date.toString(), note.trim())
        }
    }
}
