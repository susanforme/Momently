package app.momently.data

import app.momently.db.MomentlyDatabase
import app.momently.media.*
import kotlin.uuid.Uuid

internal fun MomentlyDatabase.trackMatches(pattern: String = "") =
    serverMusicQueries.trackCandidates(pattern, if (pattern.isEmpty()) -1L else 25L) { id, title, artist, album ->
        LocalMatch(id, listOfNotNull(title, artist, album).joinToString(" · "))
    }.executeAsList()

private fun String.normalized() = trim().lowercase()
private fun String?.differs(other: String?) = this != null && other != null && this != other

/** The import index is frozen until the entire reviewed page has been committed. */
internal class ServerMusic(private val db: MomentlyDatabase, private val profileId: String) {
    private val links = db.serverMusicQueries
    private val music = db.musicQueries
    private val candidates = links.trackCandidates("", -1L).executeAsList()
    private val local = candidates.associate { row ->
        row.id to LocalMatch(row.id, listOfNotNull(row.title, row.artist, row.album).joinToString(" · "))
    }
    private val titles = candidates.groupBy { it.title.normalized() }
    private val recordings = links.trackIdentities().executeAsList().groupBy({ it.song_id }, { it.recording_mbid })
    private val byRecording = recordings.flatMap { (id, keys) -> keys.map { it to id } }.groupBy({ it.first }, { it.second })

    fun contains(target: LocalMatch) = local[target.id] == target

    fun match(item: RemoteItem): ImportMatch {
        val track = item.track ?: throw ServerFailure(ServerError.RESPONSE)
        if (!validReleaseLabel(track.artist) || track.album.isNotEmpty() && !validReleaseLabel(track.album) ||
            track.albumArtist.isNotEmpty() && !validReleaseLabel(track.albumArtist) ||
            !validMusicDetails(track.artist, track.album, track.genre, track.disc, track.collaborators) ||
            track.number?.let { track.album.isEmpty() || it <= 0 } == true
        ) return ImportMatch(item, MatchKind.CONFLICT, emptyList())
        val prior = links.trackLink(profileId, item.id).executeAsOneOrNull()
        if (prior != null) {
            val target = local[prior.song_id]
            val changed = prior.artist_remote.differs(track.artistId) || prior.album_remote.differs(track.albumId) ||
                prior.recording_mbid.differs(track.recordingId) || prior.release_mbid.differs(track.releaseId) ||
                prior.artist != track.artist || prior.album != track.album ||
                prior.title != item.title && (track.recordingId == null || prior.recording_mbid != track.recordingId)
            return ImportMatch(item, if (target == null || changed) MatchKind.CONFLICT else MatchKind.LINKED,
                listOfNotNull(target))
        }
        if (incompatibleNames(track)) return ImportMatch(item, MatchKind.CONFLICT, emptyList())
        val matches = track.recordingId?.let { byRecording[it].orEmpty().distinct().mapNotNull(local::get) }.orEmpty()
        val sameTitle = titles[item.title.normalized()].orEmpty().filter {
            it.artist.normalized() == track.artist.normalized()
        }
        val options = matches.ifEmpty { sameTitle.mapNotNull { local[it.id] } }
        val kind = when {
            options.isEmpty() -> MatchKind.NEW
            options.size > 1 -> MatchKind.AMBIGUOUS
            matches.isNotEmpty() && recordings[matches.single().id].orEmpty().all { it == track.recordingId } &&
                sameTitle.any { it.id == matches.single().id && it.album.orEmpty() == track.album } -> MatchKind.EXTERNAL
            else -> MatchKind.SUGGESTED
        }
        return ImportMatch(item, kind, options)
    }

    // With homonyms, a single existing scoped binding must agree with the local ID.
    private fun resolve(candidates: List<String>, bound: List<String>): String? {
        if (bound.isEmpty() && candidates.isEmpty()) return null
        val match = if (bound.isEmpty()) candidates.singleOrNull() else bound.singleOrNull()?.takeIf { it in candidates }
        return match ?: throw ServerFailure(ServerError.STALE)
    }

    private fun performer(name: String, remote: String? = null): String? =
        resolve(music.artistByName(name).executeAsList(), remote?.let {
            links.boundPerformers(profileId, it).executeAsList()
        }.orEmpty())

    private fun release(owner: String, track: RemoteTrack): String? =
        resolve(music.albumByName(owner, track.album).executeAsList(), track.albumId?.let {
            links.boundReleases(profileId, it).executeAsList()
        }.orEmpty())

    private fun artist(name: String, remote: String? = null): String = performer(name, remote)
        ?: Uuid.random().toString().also { music.insertArtist(it, name) }

    private fun create(item: RemoteItem, track: RemoteTrack): String {
        val id = Uuid.random().toString()
        val main = artist(track.artist, track.artistId)
        music.insertSong(id, main, item.title)
        music.saveRecord(id, null, 0, "")
        if (track.album.isNotEmpty()) {
            val owner = if (track.albumArtist.isBlank() || track.albumArtist == track.artist) main else artist(track.albumArtist)
            val album = release(owner, track)
                ?: Uuid.random().toString().also { music.insertAlbum(it, owner, track.album) }
            if (owner == main) music.insertTrack(id, album, track.number?.toLong())
            else db.musicReleasesQueries.insertMusicRelease(id, album, track.disc?.toLong(), track.number?.toLong())
        }
        val disc = track.disc?.takeIf { track.albumArtist.isBlank() || track.albumArtist == track.artist }
        if (disc != null || track.genre.isNotEmpty()) db.musicDetailsQueries.insertMusicDetails(id, track.genre, disc?.toLong())
        track.collaborators.forEachIndexed { index, name ->
            db.musicDetailsQueries.insertMusicCredit(id, artist(name), index + 1L)
        }
        return id
    }

    fun save(view: String, item: RemoteItem, target: String?) {
        val track = checkNotNull(item.track)
        val prior = links.trackLink(profileId, item.id).executeAsOneOrNull()
        val song = target ?: create(item, track)
        links.saveServerTrack(profileId, item.id, view, song, item.title, track.artist, track.album,
            track.artistId ?: prior?.artist_remote, track.albumId ?: prior?.album_remote,
            track.recordingId ?: prior?.recording_mbid, track.releaseId ?: prior?.release_mbid)
    }

    private fun incompatibleNames(track: RemoteTrack): Boolean {
        try {
            val main = performer(track.artist, track.artistId)
            track.collaborators.forEach { performer(it) }
            val owner = if (track.albumArtist.isBlank() || track.albumArtist == track.artist) main
                else performer(track.albumArtist)
            if (owner != null && track.album.isNotEmpty()) release(owner, track)
        } catch (_: ServerFailure) {
            return true
        }
        if (track.artistId != null && links.artistBindings(profileId, track.artist).executeAsList()
                .any { it != track.artistId }) return true
        return track.album.isNotEmpty() && links.releaseBindings(track.artist, track.album).executeAsList().any {
            it.profile_id == profileId && it.album_remote.differs(track.albumId) || it.release_mbid.differs(track.releaseId)
        }
    }
}
