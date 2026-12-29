package app.momently.data

import app.momently.db.MomentlyDatabase
import app.momently.media.BackupSummary
import app.momently.media.CustomField
import app.momently.media.GameStatus
import app.momently.media.LibraryBackup
import app.momently.media.LibraryNotEmptyException
import app.momently.media.MAX_BACKUP_BYTES
import app.momently.media.isValidEventDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import kotlin.time.Instant

private const val FORMAT = "Momently"
private const val JOURNAL_VERSION = 1
private const val ARTWORK_VERSION = 2

// Events are civil dates without offsets. A valid day in UTC+14 can be two dates ahead of UTC-12.
internal fun latestBackupDate(now: Instant): LocalDate = now.toLocalDateTime(TimeZone.of("+14:00")).date

internal class SqlLibraryBackup(private val database: MomentlyDatabase, private val files: ArtworkFiles) : LibraryBackup {
    private val queries = database.backupQueries
    override suspend fun exportCsv(): String = database.exportCsvSummary()

    override suspend fun exportJson(includeArtwork: Boolean): String = withContext(Dispatchers.IO) {
        val snapshot = if (includeArtwork) artworkWrites.withLock { snapshot(true) } else snapshot(false)
        snapshot.validate()
        Json.encodeToString(Snapshot.serializer(), snapshot).also { it.checkSize() }
    }

    private fun snapshot(includeArtwork: Boolean): Snapshot =
        database.transactionWithResult {
            with(queries) {
                Snapshot(
                    format = FORMAT,
                    version = if (includeArtwork) ARTWORK_VERSION else JOURNAL_VERSION,
                    artwork = if (includeArtwork) database.portableArtwork(files) else null,
                    movies = backupMovies(::MovieRow).executeAsList(),
                    movieDetails = backupMovieDetails(::MovieInfoRow).executeAsList(),
                    movieWatches = backupMovieWatches(::MovieWatchRow).executeAsList(),
                    games = backupGames(::GameRow).executeAsList(),
                    sessions = backupSessions(::SessionRow).executeAsList(),
                    series = backupSeries(::SeriesRow).executeAsList(),
                    seasons = backupSeasons(::SeasonRow).executeAsList(),
                    episodes = backupEpisodes(::EpisodeRow).executeAsList(),
                    episodeWatches = backupEpisodeWatches(::EpisodeWatchRow).executeAsList(),
                    artists = backupArtists(::ArtistRow).executeAsList(),
                    albums = backupAlbums(::AlbumRow).executeAsList(),
                    songs = backupSongs(::SongRow).executeAsList(),
                    tracks = backupTracks(::TrackRow).executeAsList(),
                    listens = backupListens(::ListenRow).executeAsList(),
                    trash = database.managementQueries.backupTrash(::TrashRow).executeAsList(),
                    customFields = database.customFieldsQueries.backupCustomFields(::FieldRow).executeAsList(),
                    tags = database.managementQueries.backupTags(::TagRow).executeAsList(),
                )
            }
        }

    override suspend fun preview(json: String): BackupSummary = withContext(Dispatchers.IO) {
        decode(json).summary(isEmpty())
    }

    override suspend fun restore(json: String): BackupSummary = withContext(Dispatchers.IO) {
        val snapshot = decode(json)
        artworkWrites.withLock { restoreChecked(snapshot) }
    }

    private fun restoreChecked(snapshot: Snapshot): BackupSummary {
        val staged = mutableListOf<String>()
        try {
            database.transaction {
                // A successful preview never authorizes overwriting intervening changes.
                if (!isEmpty()) throw LibraryNotEmptyException()
                insert(snapshot)
                snapshot.artwork?.restore(database, files, staged)
            }
        } catch (failure: Throwable) {
            staged.forEach { files.remove(true, it) }
            throw failure
        }
        return snapshot.summary(true)
    }

    private fun isEmpty() = queries.storedRows().executeAsOne() == 0L

    private fun decode(json: String): Snapshot {
        json.checkSize()
        return Json.decodeFromString(Snapshot.serializer(), json).also { it.validate() }
    }

    private fun String.checkSize() {
        require(length <= MAX_BACKUP_BYTES && encodeToByteArray().size <= MAX_BACKUP_BYTES)
    }

    private fun insert(snapshot: Snapshot) = with(database) {
        snapshot.movies.forEach {
            libraryQueries.insertMovie(it.id, it.title, it.year)
            backupQueries.restoreMovieRecord(it.id, it.rating, it.favorite, it.seenWithoutHistory, it.positionTicks)
        }
        snapshot.movieDetails.forEach {
            movieDetailsQueries.saveDetails(
                it.movieId, it.originalTitle, it.premiereDate, it.genres, it.synopsis, it.directors, it.cast, it.review,
            )
        }
        snapshot.movieWatches.forEach {
            backupQueries.restoreMovieWatch(it.id, it.movieId, it.date, it.note, it.trashedAt)
        }
        snapshot.games.forEach {
            gamesQueries.insertGame(
                it.title, it.platform, it.edition, it.status, it.priorMinutes, it.rating, it.favorite, it.notes,
                it.developer, it.publisher, it.genre, it.releaseDate, it.startedOn, it.completedOn, it.id,
            )
        }
        snapshot.sessions.forEach {
            backupQueries.restoreSession(it.id, it.gameId, it.date, it.minutes, it.trashedAt, it.note)
        }
        snapshot.series.forEach {
            seriesQueries.insertSeries(it.id, it.title)
            backupQueries.restoreSeriesRecord(it.id, it.rating, it.favorite, it.note)
        }
        snapshot.seasons.forEach { backupQueries.restoreSeason(it.id, it.seriesId, it.number) }
        snapshot.episodes.forEach {
            backupQueries.restoreEpisode(it.id, it.seasonId, it.number, it.progressMinutes, it.seenWithoutHistory)
        }
        snapshot.episodeWatches.forEach {
            backupQueries.restoreEpisodeWatch(it.id, it.episodeId, it.date, it.note, it.trashedAt)
        }
        snapshot.artists.forEach { musicQueries.insertArtist(it.id, it.name) }
        snapshot.albums.forEach { musicQueries.insertAlbum(it.id, it.artistId, it.title) }
        snapshot.songs.forEach {
            musicQueries.insertSong(it.id, it.artistId, it.title)
            backupQueries.restoreSongRecord(it.id, it.rating, it.favorite, it.note)
        }
        snapshot.tracks.forEach { musicQueries.insertTrack(it.songId, it.albumId, it.position) }
        snapshot.listens.forEach { backupQueries.restoreListen(it.id, it.songId, it.date, it.note, it.trashedAt) }
        snapshot.trash.forEach { managementQueries.trash(it.kind, it.mediaId, it.trashedAt) }
        snapshot.customFields.forEach {
            customFieldsQueries.insertCustomField(it.kind, it.mediaId, it.name, it.value)
        }
        snapshot.tags.forEach { managementQueries.addTag(it.kind, it.mediaId, it.tag) }
    }
}

@Serializable
private data class Snapshot(
    val format: String,
    val version: Int,
    val movies: List<MovieRow>,
    val movieDetails: List<MovieInfoRow> = emptyList(),
    val movieWatches: List<MovieWatchRow>,
    val games: List<GameRow>,
    val sessions: List<SessionRow>,
    val series: List<SeriesRow>,
    val seasons: List<SeasonRow>,
    val episodes: List<EpisodeRow>,
    val episodeWatches: List<EpisodeWatchRow>,
    val artists: List<ArtistRow>,
    val albums: List<AlbumRow>,
    val songs: List<SongRow>,
    val tracks: List<TrackRow>,
    val listens: List<ListenRow>,
    val trash: List<TrashRow> = emptyList(),
    val customFields: List<FieldRow> = emptyList(),
    val tags: List<TagRow> = emptyList(),
    val artwork: PortableArtwork? = null,
) {
    fun summary(canRestore: Boolean) = BackupSummary(
        movies.size, games.size, series.size, songs.size,
        movieWatches.size + sessions.size + episodeWatches.size + listens.size,
        canRestore,
        artwork?.covers?.count { it.original != null } ?: 0,
        artwork?.links?.size ?: 0,
        artwork?.covers?.any { it.original != null && it.sha256 == null } == true,
    )

    fun validate() {
        require(format == FORMAT && (version == JOURNAL_VERSION || version == ARTWORK_VERSION))
        require(version != ARTWORK_VERSION || artwork != null)
        val latest = latestBackupDate(Clock.System.now())
        fun validateDate(text: String) {
            val date = LocalDate.parse(text)
            require(date.toString() == text && isValidEventDate(date, latest))
        }
        fun validateRecord(title: String, rating: Long?, favorite: Long) {
            require(title.isNotBlank() && (rating == null || rating in 0L..20L) && favorite in 0L..1L)
        }
        val movieIds = movies.ids { it.id }
        movies.forEach {
            validateRecord(it.title, it.rating, it.favorite)
            require(it.year == null || it.year in 1L..9999L)
            require(it.seenWithoutHistory in 0L..1L && it.positionTicks >= 0)
        }
        val releaseYears = movies.associate { it.id to it.year }
        movieDetails.requireUnique { it.movieId }
        movieDetails.forEach {
            require(it.movieId in movieIds)
            it.premiereDate?.let { text ->
                val date = LocalDate.parse(text)
                require(date.toString() == text && date.year.toLong() == releaseYears[it.movieId])
            }
        }
        movieWatches.ids { it.id }
        movieWatches.forEach {
            require(it.trashedAt == null || it.trashedAt > 0)
            require(it.movieId in movieIds)
            it.date?.let(::validateDate)
        }

        val gameIds = games.ids { it.id }
        games.forEach {
            validateRecord(it.title, it.rating, it.favorite)
            it.releaseDate?.let { text ->
                val release = LocalDate.parse(text)
                require(release.year in 1..9999 && release.toString() == text)
            }
            it.startedOn?.let(::validateDate)
            it.completedOn?.let(::validateDate)
            require(it.startedOn == null || it.completedOn == null || it.startedOn <= it.completedOn)
            require(it.priorMinutes in 0L..Int.MAX_VALUE && GameStatus.entries.any { status -> status.name == it.status })
        }
        sessions.ids { it.id }
        sessions.forEach {
            require(it.trashedAt == null || it.trashedAt > 0)
            require(it.gameId in gameIds && it.minutes in 1L..Int.MAX_VALUE)
            validateDate(it.date)
        }

        val seriesIds = series.ids { it.id }
        series.forEach { validateRecord(it.title, it.rating, it.favorite) }
        val seasonIds = seasons.ids { it.id }
        seasons.requireUnique { it.seriesId to it.number }
        seasons.forEach { require(it.seriesId in seriesIds && it.number in 0L..Int.MAX_VALUE) }
        val episodeIds = episodes.ids { it.id }
        episodes.requireUnique { it.seasonId to it.number }
        episodes.forEach {
            require(it.seenWithoutHistory in 0L..1L)
            require(it.seasonId in seasonIds && it.number in 1L..Int.MAX_VALUE && it.progressMinutes in 0L..Int.MAX_VALUE)
        }
        episodeWatches.ids { it.id }
        episodeWatches.forEach {
            require(it.trashedAt == null || it.trashedAt > 0)
            require(it.episodeId in episodeIds)
            it.date?.let(::validateDate)
        }

        // Song edits may leave unused artists, but an artist-only archive would be invisible.
        require(artists.isEmpty() || songs.isNotEmpty())
        val artistIds = artists.ids { it.id }
        artists.requireUnique { it.name }
        artists.forEach { require(it.name.isNotBlank()) }
        albums.ids { it.id }
        albums.requireUnique { it.artistId to it.title }
        albums.forEach { require(it.artistId in artistIds && it.title.isNotBlank()) }
        val songIds = songs.ids { it.id }
        songs.forEach {
            require(it.artistId in artistIds)
            validateRecord(it.title, it.rating, it.favorite)
        }
        val artistByAlbum = albums.associate { it.id to it.artistId }
        val artistBySong = songs.associate { it.id to it.artistId }
        tracks.requireUnique { it.songId }
        tracks.forEach {
            require(it.songId in songIds && artistByAlbum[it.albumId] == artistBySong[it.songId])
            require(it.position == null || it.position in 1L..Int.MAX_VALUE)
        }
        listens.ids { it.id }
        listens.forEach {
            require(it.trashedAt == null || it.trashedAt > 0)
            require(it.songId in songIds)
            validateDate(it.date)
        }
        val owners = mapOf("MOVIE" to movieIds, "GAME" to gameIds, "SERIES" to seriesIds, "MUSIC" to songIds)
        artwork?.validate(owners, requireDigest = version == ARTWORK_VERSION)
        trash.requireUnique { it.kind to it.mediaId }
        trash.forEach { require(it.mediaId in owners[it.kind].orEmpty() && it.trashedAt > 0) }
        customFields.requireUnique { Triple(it.kind, it.mediaId, it.name) }
        customFields.forEach {
            require(it.mediaId in owners[it.kind].orEmpty())
            CustomField(it.name, it.value)
        }
        tags.requireUnique { it }
        tags.forEach { require(it.mediaId in owners[it.kind].orEmpty() && checkedTag(it.tag) == it.tag) }
    }
}

private inline fun <T> List<T>.ids(key: (T) -> String): Set<String> =
    requireUnique(key).also { ids -> require(ids.none { it.isBlank() || '\u0000' in it }) }

private inline fun <T, K> List<T>.requireUnique(key: (T) -> K): Set<K> =
    mapTo(mutableSetOf(), key).also { require(it.size == size) }

@Serializable
private data class MovieRow(
    val id: String, val title: String, val year: Long?, val rating: Long?, val favorite: Long,
    val seenWithoutHistory: Long = 0,
    val positionTicks: Long = 0,
)

@Serializable
private data class MovieInfoRow(
    val movieId: String, val originalTitle: String, val premiereDate: String?, val genres: String,
    val synopsis: String, val directors: String, val cast: String, val review: String,
)

@Serializable
private data class MovieWatchRow(val id: String, val movieId: String, val date: String?, val note: String, val trashedAt: Long? = null)

@Serializable
private data class GameRow(
    val id: String, val title: String, val platform: String, val edition: String, val status: String,
    val priorMinutes: Long, val rating: Long?, val favorite: Long, val notes: String,
    val developer: String = "", val publisher: String = "", val genre: String = "",
    val releaseDate: String? = null, val startedOn: String? = null, val completedOn: String? = null,
)

@Serializable
private data class SessionRow(
    val id: String, val gameId: String, val date: String, val minutes: Long,
    val trashedAt: Long? = null, val note: String = "",
)

@Serializable
private data class SeriesRow(val id: String, val title: String, val rating: Long?, val favorite: Long, val note: String)

@Serializable
private data class SeasonRow(val id: String, val seriesId: String, val number: Long)

@Serializable
private data class EpisodeRow(
    val id: String, val seasonId: String, val number: Long, val progressMinutes: Long,
    val seenWithoutHistory: Long = 0,
)

@Serializable
private data class EpisodeWatchRow(val id: String, val episodeId: String, val date: String?, val note: String, val trashedAt: Long? = null)

@Serializable
private data class ArtistRow(val id: String, val name: String)

@Serializable
private data class AlbumRow(val id: String, val artistId: String, val title: String)

@Serializable
private data class SongRow(
    val id: String, val artistId: String, val title: String, val rating: Long?, val favorite: Long, val note: String,
)

@Serializable
private data class TrackRow(val songId: String, val albumId: String, val position: Long?)

@Serializable
private data class ListenRow(val id: String, val songId: String, val date: String, val note: String, val trashedAt: Long? = null)

@Serializable
private data class TrashRow(val kind: String, val mediaId: String, val trashedAt: Long)

@Serializable
private data class FieldRow(val kind: String, val mediaId: String, val name: String, val value: String)

@Serializable
private data class TagRow(val kind: String, val mediaId: String, val tag: String)
