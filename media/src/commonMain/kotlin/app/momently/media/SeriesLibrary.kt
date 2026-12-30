package app.momently.media

import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDate

data class SeriesDraft(
    val title: String,
    val rating: Int? = null,
    val favorite: Boolean = false,
    val note: String = "",
)

data class SeriesEntry(val id: String, val details: SeriesDraft, val seasons: List<SeriesSeason>) {
    // Season zero is reserved for specials. Rewatches never increase the episode count.
    private val regular = seasons.filter { it.number > 0 }
    val watchedCount = regular.sumOf { it.episodes.count { e -> e.watched } }
    val savedCount = regular.sumOf { it.episodes.size }
    // Only known seasons count. An absent or outdated estimate must not imply 100% completion.
    val expectedCount: Long? = if (regular.isEmpty() || regular.any { it.usableEstimate == null }) null
        else regular.sumOf { checkNotNull(it.usableEstimate).toLong() }
}

data class SeriesSeason(
    val id: String,
    val number: Int,
    val episodes: List<SeriesEpisode>,
    val expectedEpisodes: Int? = null,
) {
    val usableEstimate: Int? get() = expectedEpisodes?.takeIf { it >= episodes.size }

    // Use gaps only for an explicitly numbered 1..N season. Never materialize an entire range.
    val nextUnwatched: Int? get() {
        val estimate = usableEstimate
        if (estimate == null || episodes.any { it.number > estimate }) {
            return episodes.firstOrNull { !it.watched }?.number
        }
        var next = 1
        for (episode in episodes) {
            if (episode.number != next || !episode.watched) return next
            if (next == estimate) return null
            next++
        }
        return next
    }
}

data class SeriesEpisode(
    val id: String,
    val number: Int,
    val progressMinutes: Int,
    val watches: List<Watch>,
    val seenWithoutHistory: Boolean = false,
    val title: String = "",
    val airedOn: LocalDate? = null,
    val origin: EpisodeOrigin? = null,
) {
    val watched: Boolean get() = seenWithoutHistory || watches.isNotEmpty()
}

/** A null ID means the user explicitly approved creating a missing episode number. */
data class EpisodeMark(val number: Int, val expectedId: String?)

interface SeriesLibrary {
    val mappings: EpisodeMappings? get() = null
    val entries: Flow<List<SeriesEntry>>
    suspend fun addSeries(draft: SeriesDraft, source: MetadataCandidate? = null): String
    suspend fun editSeries(id: String, draft: SeriesDraft)
    suspend fun appendEpisodes(seriesId: String, catalog: EpisodeCatalog, selectedIds: Set<String>): Int
    suspend fun saveSeasonDetails(seriesId: String, season: Int, expectedEpisodes: Int?)
    suspend fun saveEpisodeDetails(seriesId: String, season: Int, episode: Int, title: String, airedOn: LocalDate?)

    /** A completed viewing clears the current resume position, not earlier history. */
    suspend fun recordEpisode(seriesId: String, season: Int, episode: Int, watch: WatchDraft)
    suspend fun editEpisodeWatch(watchId: String, watch: WatchDraft)
    /** Atomic status-only edits. Real observations and progress are never changed. */
    suspend fun setEpisodeMarks(seriesId: String, season: Int, episodes: List<EpisodeMark>, watched: Boolean)
    suspend fun clearSeenFlag(episodeId: String)
    suspend fun saveProgress(seriesId: String, season: Int, episode: Int, minutes: Int)
}
