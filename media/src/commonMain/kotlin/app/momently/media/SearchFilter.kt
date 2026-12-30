package app.momently.media

import kotlinx.datetime.LocalDate

enum class SearchStatus(val kind: MediaKind) {
    MOVIE_WATCHED(MediaKind.MOVIE),
    MOVIE_UNWATCHED(MediaKind.MOVIE),
    MOVIE_PROGRESS(MediaKind.MOVIE),
    GAME_BACKLOG(MediaKind.GAME),
    GAME_PLAYING(MediaKind.GAME),
    GAME_PAUSED(MediaKind.GAME),
    GAME_COMPLETED(MediaKind.GAME),
    GAME_DROPPED(MediaKind.GAME),
    SERIES_STARTED(MediaKind.SERIES),
    SERIES_NOT_STARTED(MediaKind.SERIES),
    SERIES_PROGRESS(MediaKind.SERIES),
    MUSIC_LISTENED(MediaKind.MUSIC),
    MUSIC_UNPLAYED(MediaKind.MUSIC),
}

/** Inclusive ranges. Years are release years; activity dates require a real, dated event.
 * Status choices are alternatives. Resume positions can coexist with previous viewings.
 */
data class SearchFilter(
    val kinds: Set<MediaKind> = emptySet(),
    val favoritesOnly: Boolean = false,
    val minRating: Int? = null,
    val maxRating: Int? = null,
    val fromYear: Int? = null,
    val toYear: Int? = null,
    val tags: Set<String> = emptySet(),
    val statuses: Set<SearchStatus> = emptySet(),
    val activityFrom: LocalDate? = null,
    val activityTo: LocalDate? = null,
    val progress: ProgressFilter? = null,
    val tracksOnly: Boolean = false,
) {
    init {
        validateRating(minRating)
        validateRating(maxRating)
        require((minRating ?: 0) <= (maxRating ?: 20))
        require((fromYear ?: 1) in 1..(toYear ?: 9999) && (toYear ?: 9999) <= 9999)
        require(activityFrom == null || activityFrom.year in 1..9999)
        require(activityTo == null || activityTo.year in 1..9999)
        require(activityFrom == null || activityTo == null || activityFrom <= activityTo)
    }

    val active: Boolean get() = tracksOnly || progress != null || kinds.isNotEmpty() || favoritesOnly || minRating != null ||
        maxRating != null || fromYear != null || toYear != null || tags.isNotEmpty() ||
        statuses.isNotEmpty() || activityFrom != null || activityTo != null
}

enum class ProgressFilter { ACTIVE, FINISHED }
