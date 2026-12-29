package app.momently.media

import kotlinx.coroutines.flow.Flow

data class SeriesDraft(
    val title: String,
    val rating: Int? = null,
    val favorite: Boolean = false,
    val note: String = "",
)

data class SeriesEntry(val id: String, val details: SeriesDraft, val seasons: List<SeriesSeason>) {
    // Season zero is reserved for specials. Rewatches never increase the episode count.
    val watchedCount = seasons.filter { it.number > 0 }.sumOf { it.episodes.count { e -> e.watched } }
}

data class SeriesSeason(val id: String, val number: Int, val episodes: List<SeriesEpisode>)

data class SeriesEpisode(
    val id: String,
    val number: Int,
    val progressMinutes: Int,
    val watches: List<Watch>,
    val seenWithoutHistory: Boolean = false,
) {
    val watched: Boolean get() = seenWithoutHistory || watches.isNotEmpty()
}

/** A null ID means the user explicitly approved creating a missing episode number. */
data class EpisodeMark(val number: Int, val expectedId: String?)

interface SeriesLibrary {
    val entries: Flow<List<SeriesEntry>>
    suspend fun addSeries(draft: SeriesDraft): String
    suspend fun editSeries(id: String, draft: SeriesDraft)

    /** A completed viewing clears the current resume position, not earlier history. */
    suspend fun recordEpisode(seriesId: String, season: Int, episode: Int, watch: WatchDraft)
    suspend fun editEpisodeWatch(watchId: String, watch: WatchDraft)
    /** Atomic status-only edits. Real observations and progress are never changed. */
    suspend fun setEpisodeMarks(seriesId: String, season: Int, episodes: List<EpisodeMark>, watched: Boolean)
    suspend fun clearSeenFlag(episodeId: String)
    suspend fun saveProgress(seriesId: String, season: Int, episode: Int, minutes: Int)
}
