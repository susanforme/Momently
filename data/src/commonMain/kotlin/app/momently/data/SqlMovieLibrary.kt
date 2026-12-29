package app.momently.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.momently.db.MomentlyDatabase
import app.momently.media.MediaKind
import app.momently.media.MetadataCandidate
import app.momently.media.Movie
import app.momently.media.MovieLibrary
import app.momently.media.ProviderId
import app.momently.media.Watch
import app.momently.media.WatchDraft
import app.momently.media.validateMovie
import app.momently.media.validateRating
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlin.uuid.Uuid

internal class SqlMovieLibrary(private val database: MomentlyDatabase) : MovieLibrary {
    private val queries = database.libraryQueries

    override val entries: Flow<List<Movie>> = queries.library()
        .asFlow()
        .mapToList(Dispatchers.IO)
        .map { rows ->
            rows.groupBy { it.movieId }.values.map { history ->
                val movie = history.first()
                Movie(
                    id = movie.movieId,
                    title = movie.title,
                    year = movie.release_year?.toInt(),
                    rating = movie.rating?.toInt(),
                    favorite = movie.favorite == 1L,
                    seenWithoutHistory = movie.seen_without_history == 1L,
                    positionTicks = movie.position_ticks,
                    watches = history.mapNotNull { row ->
                        row.watchId?.let { id ->
                            Watch(id, row.watched_on?.let { LocalDate.parse(it) }, row.note.orEmpty())
                        }
                    },
                )
            }
        }
        .flowOn(Dispatchers.IO)

    override suspend fun addMovie(
        title: String,
        year: Int?,
        rating: Int?,
        firstWatch: WatchDraft?,
        source: MetadataCandidate?,
    ): String = withContext(Dispatchers.IO) {
        validateMovie(title, year, rating)
        val id = Uuid.random().toString()
        queries.transaction {
            queries.insertMovie(id, title.trim(), year?.toLong())
            queries.insertPersonal(id, rating?.toLong())
            firstWatch?.let { insertWatch(id, it) }
            if (source != null) {
                // A lookup is optional. Reject stale or malformed links without committing half a movie.
                require(source.provider == ProviderId.WIKIDATA && source.externalId.matches(Regex("Q[1-9][0-9]{0,17}")))
                require(source.sourceUrl == "https://www.wikidata.org/wiki/${source.externalId}" && source.title.isNotBlank())
                database.enrichmentQueries.saveLink(
                    MediaKind.MOVIE.name, id, source.provider.name, source.externalId, source.title,
                    source.description, source.language, source.sourceUrl, null,
                )
            }
        }
        id
    }

    override suspend fun addWatch(movieId: String, watch: WatchDraft) = withContext(Dispatchers.IO) {
        queries.transaction { insertWatch(movieId, watch) }
    }

    override suspend fun editWatch(watchId: String, watch: WatchDraft) = withContext(Dispatchers.IO) {
        queries.transaction {
            val count = queries.updateWatch(watch.date?.toString(), watch.note, watchId).value
            check(count == 1L) { "Viewing no longer exists" }
        }
    }

    override suspend fun setPosition(movieId: String, ticks: Long) = withContext(Dispatchers.IO) {
        require(ticks >= 0)
        queries.transaction {
            check(queries.setMoviePosition(ticks, movieId).value == 1L) { "Movie no longer exists" }
        }
    }

    override suspend fun setRating(movieId: String, rating: Int?) = withContext(Dispatchers.IO) {
        validateRating(rating)
        queries.transaction {
            val count = queries.updateRating(rating?.toLong(), movieId).value
            check(count == 1L) { "Movie no longer exists" }
        }
    }

    override suspend fun editMovie(movieId: String, title: String, year: Int?) = withContext(Dispatchers.IO) {
        validateMovie(title, year, rating = null)
        queries.transaction {
            val count = queries.updateMovie(title.trim(), year?.toLong(), movieId).value
            check(count == 1L) { "Movie no longer exists" }
        }
    }

    override suspend fun setFavorite(movieId: String, favorite: Boolean) = withContext(Dispatchers.IO) {
        queries.transaction {
            val count = queries.updateFavorite(if (favorite) 1L else 0L, movieId).value
            check(count == 1L) { "Movie no longer exists" }
        }
    }

    override suspend fun setSeenWithoutHistory(movieId: String, seen: Boolean) = withContext(Dispatchers.IO) {
        queries.transaction {
            val count = queries.updateSeenWithoutHistory(if (seen) 1L else 0L, movieId).value
            check(count == 1L) { "Movie no longer exists" }
        }
    }

    private fun insertWatch(movieId: String, watch: WatchDraft) {
        queries.insertWatch(Uuid.random().toString(), movieId, watch.date?.toString(), watch.note)
        queries.setMoviePosition(0, movieId)
    }
}
