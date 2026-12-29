package app.momently.media

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlin.time.Clock

fun isValidEventDate(
    date: LocalDate,
    today: LocalDate = Clock.System.todayIn(TimeZone.currentSystemDefault()),
): Boolean = date.year > 0 && date <= today

fun validateMovie(title: String, year: Int?, rating: Int?) {
    require(title.isNotBlank()) { "Title must contain text" }
    require(year == null || year in 1..9999) { "Year must be between 1 and 9999" }
    validateRating(rating)
}

fun validateRating(rating: Int?) {
    require(rating == null || rating in 0..20) { "Rating must be between 0 and 20 half points" }
}
