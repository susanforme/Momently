package app.momently.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.momently.db.MomentlyDatabase
import app.momently.media.MediaHit
import app.momently.media.MediaKind
import app.momently.media.SearchFilter
import app.momently.media.SearchPage
import app.momently.media.SearchStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

internal fun MomentlyDatabase.availableTags() =
    searchQueries.availableTags().asFlow().mapToList(Dispatchers.IO)

internal fun MomentlyDatabase.searchMediaPage(term: String, filter: SearchFilter, limit: Int): Flow<SearchPage> {
    require(limit > 0)
    // Fetch one sentinel. A new prefix avoids shifted offsets when a live result changes between requests.
    return searchMedia(term, filter, limit.toLong() + 1).map { rows ->
        if (rows.size > limit) SearchPage(rows.take(limit), true) else SearchPage(rows, false)
    }
}

internal fun MomentlyDatabase.searchMedia(
    term: String, filter: SearchFilter, rowLimit: Long = -1L,
): Flow<List<MediaHit>> {
    val text = term.trim()
    if (text.isEmpty() && !filter.active) return flowOf(emptyList())

    // Missing ratings and years participate only when that range is inactive.
    val includeUnrated = filter.minRating == null && filter.maxRating == null
    val includeUndated = filter.fromYear == null && filter.toYear == null
    val literal = text.replace("!", "!!").replace("%", "!%").replace("_", "!_")
    return searchQueries.findMedia(
        kinds = filter.kinds.ifEmpty { MediaKind.entries.toSet() }.map { it.name },
        favorite = if (filter.favoritesOnly) 1L else 0L,
        lowRating = if (includeUnrated) -1L else filter.minRating?.toLong() ?: 0L,
        highRating = filter.maxRating?.toLong() ?: 20L,
        lowYear = if (includeUndated) 0L else filter.fromYear?.toLong() ?: 1L,
        highYear = filter.toYear?.toLong() ?: 9999L,
        tagCount = filter.tags.size.toLong(), tags = filter.tags,
        progress = filter.progress?.name ?: "ALL",
        statusCount = filter.statuses.size.toLong(),
        statuses = filter.statuses.map { it.name },
        progressKinds = filter.statuses.filter {
            it == SearchStatus.MOVIE_PROGRESS || it == SearchStatus.SERIES_PROGRESS
        }.map { it.kind.name },
        allDates = if (filter.activityFrom == null && filter.activityTo == null) 1L else 0L,
        firstDate = filter.activityFrom?.toString() ?: "0001-01-01",
        lastDate = filter.activityTo?.toString() ?: "9999-12-31",
        pattern = "%$literal%",
        rowLimit = rowLimit,
    ) { kind, id, title, detail, extra, rating, favorite, date, episodes, year ->
        val subtitle = listOf(detail, extra).filter { it.isNotBlank() }.joinToString(" · ")
        MediaHit(MediaKind.valueOf(kind), id, title, subtitle, rating?.toInt(), favorite == 1L,
            date?.let { kotlinx.datetime.LocalDate.parse(it) }, episodes?.takeIf { it > 0 },
            year?.toInt()?.takeIf { kind == MediaKind.GAME.name })
    }.asFlow().mapToList(Dispatchers.IO)
}
