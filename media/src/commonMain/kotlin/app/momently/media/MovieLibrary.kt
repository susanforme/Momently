package app.momently.media

import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDate

data class Movie(
    val id: String,
    val title: String,
    val year: Int?,
    val rating: Int?,
    val watches: List<Watch>,
    val favorite: Boolean = false,
    val seenWithoutHistory: Boolean = false,
    val positionTicks: Long = 0,
    val details: MovieInfo = MovieInfo(),
    val editions: List<MovieEdition> = emptyList(),
) {
    val watched: Boolean get() = seenWithoutHistory || watches.isNotEmpty()
}

/** Local film information. The personal review belongs to the film, independently of any viewing. */
data class MovieInfo(
    val originalTitle: String = "",
    val premiereDate: LocalDate? = null,
    val genres: String = "",
    val synopsis: String = "",
    val directors: String = "",
    val cast: String = "",
    val review: String = "",
) {
    init {
        require(premiereDate == null || premiereDate.year in 1..9999)
    }

    fun releaseYear(year: Int?): Int? {
        require(year == null || premiereDate == null || year == premiereDate.year)
        return year ?: premiereDate?.year
    }
}

data class Watch(val id: String, val date: LocalDate?, val note: String, val editionId: String? = null)

/** A null date is a real viewing on an unknown day, distinct from a status-only mark. */
data class WatchDraft(val date: LocalDate?, val note: String = "") {
    init {
        require(date == null || isValidEventDate(date)) { "Invalid viewing date" }
    }
}

/** Ratings use half points (0..20); null means unrated. */
interface MovieLibrary {
    val entries: Flow<List<Movie>>
    suspend fun addMovie(
        title: String, year: Int?, rating: Int?, firstWatch: WatchDraft?, source: MetadataCandidate? = null,
        details: MovieInfo = MovieInfo(), seenWithoutHistory: Boolean = false,
    ): String
    suspend fun saveEdition(movieId: String, expected: MovieEdition?, draft: EditionDraft): String =
        error("Movie editions unavailable")
    suspend fun setEditionPosition(movieId: String, editionId: String, ticks: Long): Unit =
        error("Movie editions unavailable")
    suspend fun addEditionWatch(movieId: String, editionId: String, watch: WatchDraft): Unit =
        error("Movie editions unavailable")
    suspend fun assignEdition(watchId: String, editionId: String?): Unit =
        error("Movie editions unavailable")
    suspend fun addWatch(movieId: String, watch: WatchDraft)
    suspend fun editWatch(watchId: String, watch: WatchDraft)
    /** Correct a viewing and its optional edition together. */
    suspend fun editWatch(watchId: String, watch: WatchDraft, editionId: String?)
    /** Omit details to keep existing fields. Pass an empty MovieInfo to clear them. */
    suspend fun editMovie(movieId: String, title: String, year: Int?, details: MovieInfo? = null)
    suspend fun setFavorite(movieId: String, favorite: Boolean)
    suspend fun setSeenWithoutHistory(movieId: String, seen: Boolean)
    suspend fun setPosition(movieId: String, ticks: Long)
    suspend fun setRating(movieId: String, rating: Int?)
}
