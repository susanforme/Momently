package app.momently.media

fun validateMovie(title: String, year: Int?, rating: Int?) {
    require(title.isNotBlank()) { "Title must contain text" }
    require(year == null || year in 1..9999) { "Year must be between 1 and 9999" }
    validateRating(rating)
}

fun validateRating(rating: Int?) {
    require(rating == null || rating in 0..20) { "Rating must be between 0 and 20 half points" }
}
