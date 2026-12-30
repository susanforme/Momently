package app.momently.data

import app.cash.sqldelight.coroutines.asFlow
import app.momently.db.MomentlyDatabase
import app.momently.media.EditionBinding
import app.momently.media.EditionDraft
import app.momently.media.MovieEdition
import app.momently.media.MediaKind
import app.momently.media.MetadataCandidate
import app.momently.media.Movie
import app.momently.media.MovieInfo
import app.momently.media.MovieLibrary
import app.momently.media.Watch
import app.momently.media.WatchDraft
import app.momently.media.validateMovie
import app.momently.media.validateRating
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlin.uuid.Uuid

internal class SqlMovieLibrary(private val database: MomentlyDatabase) : MovieLibrary {
    private val queries = database.libraryQueries
    private val info = database.movieDetailsQueries

    private val cuts = database.movieEditionsQueries

    private fun app.momently.db.Movie_edition.model(): MovieEdition = MovieEdition(
        id, EditionDraft(name, runtime_minutes?.toInt(), file_ref,
            service_profile_id?.let { EditionBinding(it, requireNotNull(service_item_id)) }), position_ticks,
    )

    override val entries: Flow<List<Movie>> = combine(queries.library().asFlow(), cuts.visibleEditions().asFlow()) { query, versions ->
            val (rows, details, editions) = database.transactionWithResult {
                Triple(query.executeAsList(), info.visibleDetails().executeAsList(), versions.executeAsList())
            }
            val byWork = editions.groupBy({ it.movie_id }, { it.model() })
            val byMovie = details.associate { row ->
                row.movie_id to MovieInfo(
                    row.original_title, row.premiere_date?.let { LocalDate.parse(it) }, row.genres,
                    row.synopsis, row.directors, row.cast_names, row.review,
                )
            }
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
                    details = byMovie[movie.movieId] ?: MovieInfo(),
                    editions = byWork[movie.movieId].orEmpty(),
                    watches = history.mapNotNull { row ->
                        row.watchId?.let { id ->
                            Watch(id, row.watched_on?.let { LocalDate.parse(it) }, row.note.orEmpty(), row.edition_id)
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
        details: MovieInfo,
        seenWithoutHistory: Boolean,
    ): String = withContext(Dispatchers.IO) {
        require(!seenWithoutHistory || firstWatch == null)
        val releaseYear = details.releaseYear(year)
        validateMovie(title, releaseYear, rating)
        val id = Uuid.random().toString()
        queries.transaction {
            queries.insertMovie(id, title.trim(), releaseYear?.toLong())
            queries.insertPersonal(id, rating?.toLong())
            if (seenWithoutHistory) check(queries.updateSeenWithoutHistory(1L, id).value == 1L)
            if (details != MovieInfo()) saveDetails(id, details)
            firstWatch?.let { insertWatch(id, it) }
            source?.let { database.attachInitialSource(MediaKind.MOVIE, id, it) }
        }
        id
    }

    private fun active(movieId: String) {
        check(database.managementQueries.ownerState(MediaKind.MOVIE.name, movieId).executeAsOneOrNull() == false)
    }

    override suspend fun saveEdition(movieId: String, expected: MovieEdition?, draft: EditionDraft) =
        withContext(Dispatchers.IO) {
            database.transactionWithResult {
                active(movieId)
                val id = expected?.id ?: Uuid.random().toString()
                val server = draft.binding
                if (server != null) require(cuts.validBinding(movieId, server.profileId, server.remoteId).executeAsOne() == 1L)
                if (expected == null) {
                    cuts.addEdition(id, movieId, draft.name.trim(), draft.runtimeMinutes?.toLong(), draft.fileRef,
                        server?.profileId, server?.remoteId)
                } else {
                    check(cuts.getEdition(id, movieId).executeAsOneOrNull()?.model() == expected)
                    check(cuts.editEdition(draft.name.trim(), draft.runtimeMinutes?.toLong(), draft.fileRef,
                        server?.profileId, server?.remoteId, id, movieId).value == 1L)
                }
                id
            }
        }

    override suspend fun setEditionPosition(movieId: String, editionId: String, ticks: Long) = withContext(Dispatchers.IO) {
        require(ticks >= 0)
        database.transaction {
            active(movieId)
            check(cuts.movePosition(ticks, editionId, movieId).value == 1L)
        }
    }

    override suspend fun addEditionWatch(movieId: String, editionId: String, watch: WatchDraft) = withContext(Dispatchers.IO) {
        database.transaction {
            active(movieId)
            val id = Uuid.random().toString()
            queries.insertWatch(id, movieId, watch.date?.toString(), watch.note)
            check(cuts.assignWatch(id, editionId).value == 1L)
            check(cuts.movePosition(0L, editionId, movieId).value == 1L)
        }
    }

    override suspend fun assignEdition(watchId: String, editionId: String?) = withContext(Dispatchers.IO) {
        database.transaction { setWatchEdition(watchId, editionId) }
    }

    private fun setWatchEdition(watchId: String, editionId: String?) {
        active(cuts.watchOwner(watchId).executeAsOne())
        cuts.unassignWatch(watchId)
        if (editionId != null) check(cuts.assignWatch(watchId, editionId).value == 1L)
    }

    override suspend fun addWatch(movieId: String, watch: WatchDraft) = withContext(Dispatchers.IO) {
        queries.transaction { insertWatch(movieId, watch) }
    }

    override suspend fun editWatch(watchId: String, watch: WatchDraft) = withContext(Dispatchers.IO) {
        queries.transaction { updateViewing(watchId, watch) }
    }

    override suspend fun editWatch(watchId: String, watch: WatchDraft, editionId: String?) = withContext(Dispatchers.IO) {
        database.transaction {
            updateViewing(watchId, watch)
            setWatchEdition(watchId, editionId)
        }
    }

    private fun updateViewing(watchId: String, watch: WatchDraft) {
        val count = queries.updateWatch(watch.date?.toString(), watch.note, watchId).value
        check(count == 1L) { "Viewing no longer exists" }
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

    override suspend fun editMovie(movieId: String, title: String, year: Int?, details: MovieInfo?) =
        withContext(Dispatchers.IO) {
            queries.transaction {
                val current = details ?: MovieInfo(
                    premiereDate = info.existingDetails(movieId).executeAsOneOrNull()?.premiere_date?.let { LocalDate.parse(it) },
                )
                val releaseYear = current.releaseYear(year)
                validateMovie(title, releaseYear, rating = null)
                val count = queries.updateMovie(title.trim(), releaseYear?.toLong(), movieId).value
                check(count == 1L) { "Movie no longer exists" }
                if (details != null) {
                    if (details == MovieInfo()) info.clearDetails(movieId) else saveDetails(movieId, details)
                }
            }
        }

    private fun saveDetails(id: String, details: MovieInfo) {
        info.saveDetails(
            id, details.originalTitle.trim(), details.premiereDate?.toString(), details.genres.trim(),
            details.synopsis.trim(), details.directors.trim(), details.cast.trim(), details.review.trim(),
        )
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
