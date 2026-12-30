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

    private val releases = db.musicReleasesQueries

    override val songs = combine(
        queries.allSongs().asFlow(), details.songMusicDetails().asFlow(), releases.visibleMusicReleases().asFlow(),
    ) { songs, extras, albums ->
        // Independent projections avoid multiplying listens by guest and album counts.
        val (rows, credits, editions) = db.transactionWithResult {
            Triple(songs.executeAsList(), extras.executeAsList(), albums.executeAsList())
        }
        val byRecording = editions.groupBy({ it.song_id }) {
            MusicRelease(it.album_id, it.artist_id, it.name, it.title, it.disc?.toInt(), it.position?.toInt())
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
                releases = byRecording[row.songId].orEmpty(),
            )
        }
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    private fun artistId(name: String): String = queries.artistByName(name).executeAsOneOrNull()
        ?: Uuid.random().toString().also { queries.insertArtist(it, name) }

    private fun albumId(artist: String, album: String): String = queries.albumByName(artist, album).executeAsOneOrNull()
        ?: Uuid.random().toString().also { queries.insertAlbum(it, artist, album) }

    private fun requireActive(songId: String) {
        check(db.managementQueries.ownerState("MUSIC", songId).executeAsOneOrNull() == false)
    }

    override suspend fun addRelease(
        songId: String, artist: String, album: String, disc: Int?, track: Int?, expectedRecording: String?,
    ) =
        withContext(Dispatchers.IO) {
            require(validReleaseLabel(artist.trim()) && validReleaseLabel(album.trim()))
            require((disc == null || disc > 0) && (track == null || track > 0))
            queries.transaction {
                requireActive(songId)
                if (expectedRecording != null) {
                    val current = db.enrichmentQueries.metadataLinks(MediaKind.MUSIC.name, songId)
                        .executeAsList().singleOrNull { it.provider == ProviderId.MUSICBRAINZ.name }
                    check(current?.external_id == expectedRecording) { "Recording link changed" }
                }
                val albumId = albumId(artistId(artist.trim()), album.trim())
                check(!releases.musicAlbumLinked(songId, albumId).executeAsOne()) { "Album already linked" }
                check(releases.insertMusicRelease(songId, albumId, disc?.toLong(), track?.toLong()).value == 1L)
            }
        }

    override suspend fun removeRelease(songId: String, release: MusicRelease) = withContext(Dispatchers.IO) {
        queries.transaction {
            requireActive(songId)
            val deleted = releases.removeMusicRelease(songId, release.albumId,
                release.disc?.toLong() ?: 0L, release.track?.toLong() ?: 0L)
            check(deleted.value == 1L) { "Album link changed" }
        }
    }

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
                val albumId = albumId(mainArtist, album)
                check(!releases.musicAlbumLinked(id, albumId).executeAsOne()) { "Album already linked" }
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
