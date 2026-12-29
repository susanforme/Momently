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
)

data class Watch(val id: String, val date: LocalDate?, val note: String)

/** A null date means watched on an unknown day. No watch means on the watchlist. */
data class WatchDraft(val date: LocalDate?, val note: String = "") {
    init {
        require(date == null || isValidEventDate(date)) { "Invalid viewing date" }
    }
}

/** Ratings use half points (0..20); null means unrated. */
interface MovieLibrary {
    val movies: Flow<List<Movie>>
    suspend fun addMovie(title: String, year: Int?, rating: Int?, firstWatch: WatchDraft?): String
    suspend fun addWatch(movieId: String, watch: WatchDraft)
    suspend fun editWatch(watchId: String, watch: WatchDraft)
    suspend fun editMovie(movieId: String, title: String, year: Int?)
    suspend fun setFavorite(movieId: String, favorite: Boolean)
    suspend fun setRating(movieId: String, rating: Int?)
    fun close()
}
