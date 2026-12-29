package app.momently.data

import app.cash.sqldelight.coroutines.asFlow
import app.momently.db.MomentlyDatabase
import app.momently.media.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlin.uuid.Uuid

internal class SqlMusicLibrary(private val db: MomentlyDatabase) : MusicLibrary {
    private val queries = db.musicQueries
    private val details = db.musicDetailsQueries

    override val songs = combine(queries.allSongs().asFlow(), details.songMusicDetails().asFlow()) { songs, extras ->
        // Read the two projections from one snapshot, including when the main artist changes.
        val (rows, credits) = db.transactionWithResult {
            songs.executeAsList() to extras.executeAsList()
        }
        val bySong = credits.groupBy { it.songId }
        rows.groupBy { it.songId }.values.map { group ->
            val row = group.first()
            val info = bySong[row.songId].orEmpty()
            val first = info.firstOrNull()
            Song(
                row.songId,
                SongDraft(
                    row.title, row.artist, row.album.orEmpty(), row.position?.toInt(),
                    row.rating?.toInt(), row.favorite == 1L, row.note,
                    genre = first?.genre.orEmpty(), disc = first?.disc?.toInt(),
                    collaborators = info.mapNotNull { it.guestName },
                ),
                group.mapNotNull { event ->
                    event.listenId?.let {
                        Listen(it, LocalDate.parse(requireNotNull(event.listened_on)), event.listenNote.orEmpty())
                    }
                },
                artistId = row.artistId,
                albumId = row.albumId,
                collaboratorIds = info.mapNotNull { it.guestId },
            )
        }
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    private fun artistId(name: String): String = queries.artistByName(name).executeAsOneOrNull()
        ?: Uuid.random().toString().also { queries.insertArtist(it, name) }

    override suspend fun addSong(song: SongDraft, source: MetadataCandidate?): String = save(null, song, source)

    override suspend fun editSong(songId: String, song: SongDraft) {
        save(songId, song)
    }

    private suspend fun save(
        existing: String?, draft: SongDraft, source: MetadataCandidate? = null,
    ): String = withContext(Dispatchers.IO) {
        val title = draft.title.trim()
        val artist = draft.artist.trim()
        val album = draft.album.trim()
        val genre = draft.genre.trim()
        val collaborators = draft.collaborators.map { it.trim() }
        require(title.isNotEmpty() && artist.isNotEmpty())
        require(validMusicDetails(artist, album, genre, draft.disc, collaborators))
        draft.track?.let { require(album.isNotEmpty() && it > 0) }
        validateRating(draft.rating)
        val id = existing ?: Uuid.random().toString()
        queries.transaction {
            val mainArtist = artistId(artist)
            if (existing == null) {
                queries.insertSong(id, mainArtist, title)
            } else {
                check(queries.editSong(mainArtist, title, id).value == 1L)
                queries.removeTrack(id)
                details.deleteMusicDetails(id)
                details.deleteMusicCredits(id)
            }
            if (album.isNotEmpty()) {
                val albumId = queries.albumByName(mainArtist, album).executeAsOneOrNull()
                    ?: Uuid.random().toString().also { queries.insertAlbum(it, mainArtist, album) }
                queries.insertTrack(id, albumId, draft.track?.toLong())
            }
            if (genre.isNotEmpty() || draft.disc != null) details.insertMusicDetails(id, genre, draft.disc?.toLong())
            collaborators.forEachIndexed { index, name ->
                details.insertMusicCredit(id, artistId(name), index + 1L)
            }
            source?.let { db.attachInitialSource(MediaKind.MUSIC, id, it) }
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
