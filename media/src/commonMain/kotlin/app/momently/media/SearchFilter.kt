package app.momently.media

/** Ranges are inclusive. Years refer to known movie and game release years, ratings to personal half points. */
data class SearchFilter(
    val kinds: Set<MediaKind> = emptySet(),
    val favoritesOnly: Boolean = false,
    val minRating: Int? = null,
    val maxRating: Int? = null,
    val fromYear: Int? = null,
    val toYear: Int? = null,
    val tags: Set<String> = emptySet(),
) {
    init {
        validateRating(minRating)
        validateRating(maxRating)
        require((minRating ?: 0) <= (maxRating ?: 20))
        require((fromYear ?: 1) in 1..(toYear ?: 9999) && (toYear ?: 9999) <= 9999)
    }

    val active: Boolean get() = kinds.isNotEmpty() || favoritesOnly || minRating != null ||
        maxRating != null || fromYear != null || toYear != null || tags.isNotEmpty()
}
