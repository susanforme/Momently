package app.momently.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.momently.db.MomentlyDatabase
import app.momently.media.EpisodeCatalog
import app.momently.media.MediaKind
import app.momently.media.MetadataCandidate
import app.momently.media.EpisodeMark
import app.momently.media.EpisodeOrigin
import app.momently.media.ProviderId
import app.momently.media.SeriesDraft
import app.momently.media.SeriesEntry
import app.momently.media.SeriesEpisode
import app.momently.media.SeriesLibrary
import app.momently.media.SeriesSeason
import app.momently.media.Watch
import app.momently.media.WatchDraft
import app.momently.media.validateRating
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlin.uuid.Uuid

internal class SqlSeriesLibrary(private val db: MomentlyDatabase) : SeriesLibrary {
    override val mappings = SqlEpisodeMappings(db)
    private val queries = db.seriesQueries
    private val details = db.episodeDetailsQueries
    override val entries: Flow<List<SeriesEntry>> = queries.seriesEntries().asFlow()
        .mapToList(Dispatchers.IO)
        .map { rows ->
            rows.groupBy { it.showId }.map { (seriesId, seriesRows) ->
                val show = seriesRows.first()
                val seasons = seriesRows.groupBy { it.seasonId }.mapNotNull season@{ (seasonId, seasonRows) ->
                    if (seasonId == null) return@season null
                    val episodes = seasonRows.groupBy { it.episodeId }.mapNotNull episode@{ (episodeId, records) ->
                        if (episodeId == null) return@episode null
                        val first = records.first()
                        SeriesEpisode(
                            episodeId, checkNotNull(first.episode_number).toInt(),
                            checkNotNull(first.progress_minutes).toInt(),
                            records.mapNotNull { row ->
                                row.watchId?.let { Watch(it, row.watched_on?.let { d -> LocalDate.parse(d) }, row.watchNote.orEmpty()) }
                            },
                            seenWithoutHistory = first.seen_without_history == 1L,
                            title = first.episodeTitle.orEmpty(),
                            airedOn = first.aired_on?.let { LocalDate.parse(it) },
                            origin = first.sourceEpisodeId?.let {
                                EpisodeOrigin(ProviderId.TVMAZE, checkNotNull(first.sourceShowId), it)
                            },
                        )
                    }
                    val season = seasonRows.first()
                    SeriesSeason(seasonId, checkNotNull(season.season_number).toInt(), episodes,
                        season.expected_episodes?.toInt())
                }
                SeriesEntry(seriesId, SeriesDraft(show.title, show.rating?.toInt(), show.favorite == 1L, show.seriesNote), seasons)
            }
        }.flowOn(Dispatchers.IO)

    override suspend fun addSeries(draft: SeriesDraft, source: MetadataCandidate?) = store(null, draft, source)

    override suspend fun editSeries(id: String, draft: SeriesDraft) {
        store(id, draft)
    }

    override suspend fun appendEpisodes(seriesId: String, catalog: EpisodeCatalog, selectedIds: Set<String>) =
        db.appendCatalogEpisodes(seriesId, catalog, selectedIds)

    override suspend fun saveSeasonDetails(
        seriesId: String, season: Int, expectedEpisodes: Int?,
    ): Unit = withContext(Dispatchers.IO) {
        require(season >= 0 && (expectedEpisodes == null || expectedEpisodes > 0))
        queries.transaction {
            check(queries.activeSeries(seriesId).executeAsOneOrNull() != null)
            if (expectedEpisodes != null) queries.ensureSeason(Uuid.random().toString(), seriesId, season.toLong())
            val id = queries.seasonId(seriesId, season.toLong()).executeAsOne()
            if (expectedEpisodes == null) details.clearSeasonTotal(id)
            else {
                require(expectedEpisodes.toLong() >= details.savedEpisodeCount(id).executeAsOne())
                details.saveSeasonTotal(id, expectedEpisodes.toLong())
            }
        }
    }

    override suspend fun saveEpisodeDetails(
        seriesId: String, season: Int, episode: Int, title: String, airedOn: LocalDate?,
    ): Unit = withContext(Dispatchers.IO) {
        require(season >= 0 && episode > 0 && (airedOn == null || airedOn.year in 1..9999))
        val clear = title.isBlank() && airedOn == null
        queries.transaction {
            check(queries.activeSeries(seriesId).executeAsOneOrNull() != null)
            if (!clear) queries.ensureSeason(Uuid.random().toString(), seriesId, season.toLong())
            val seasonId = queries.seasonId(seriesId, season.toLong()).executeAsOne()
            if (!clear) queries.ensureEpisode(Uuid.random().toString(), seasonId, episode.toLong())
            val id = queries.episodeId(seasonId, episode.toLong()).executeAsOne()
            if (clear) details.clearEpisodeInfo(id)
            else details.saveEpisodeInfo(id, title.trim(), airedOn?.toString())
        }
    }

    private suspend fun store(
        existing: String?, draft: SeriesDraft, source: MetadataCandidate? = null,
    ): String = withContext(Dispatchers.IO) {
        require(draft.title.isNotBlank())
        validateRating(draft.rating)
        val id = existing ?: Uuid.random().toString()
        queries.transaction {
            if (existing == null) queries.insertSeries(id, draft.title.trim())
            else check(queries.renameSeries(draft.title.trim(), id).value == 1L)
            source?.let { db.attachInitialSource(MediaKind.SERIES, id, it) }
            queries.savePersonal(id, draft.rating?.toLong(), if (draft.favorite) 1L else 0L, draft.note)
        }
        id
    }

    override suspend fun recordEpisode(seriesId: String, season: Int, episode: Int, watch: WatchDraft) =
        updateEpisode(seriesId, season, episode, 0, watch)

    override suspend fun editEpisodeWatch(watchId: String, watch: WatchDraft) = withContext(Dispatchers.IO) {
        val count = queries.correctEpisodeWatch(watch.date?.toString(), watch.note, watchId).value
        check(count == 1L) { "Episode viewing no longer exists" }
    }

    override suspend fun setEpisodeMarks(
        seriesId: String, season: Int, episodes: List<EpisodeMark>, watched: Boolean,
    ) = withContext(Dispatchers.IO) {
        val targets = episodes.toList()
        require(season >= 0 && targets.isNotEmpty())
        require(targets.all { it.number > 0 && (watched || it.expectedId != null) })
        require(targets.distinctBy { it.number }.size == targets.size)
        queries.transaction {
            check(queries.activeSeries(seriesId).executeAsOneOrNull() != null)
            queries.ensureSeason(Uuid.random().toString(), seriesId, season.toLong())
            val seasonId = queries.seasonId(seriesId, season.toLong()).executeAsOne()
            for (target in targets) {
                val id = target.expectedId
                val result = if (id == null) {
                    queries.importMissingEpisode(Uuid.random().toString(), seasonId, target.number.toLong(), 0L, 1L)
                } else {
                    queries.applyIndependentMark(if (watched) 1L else 0L, id, seasonId, target.number.toLong())
                }
                check(result.value == 1L) { "Episode selection has changed" }
            }
        }
    }

    override suspend fun clearSeenFlag(episodeId: String) = withContext(Dispatchers.IO) {
        queries.transaction {
            check(queries.clearEpisodeSeenFlag(episodeId).value == 1L) { "Episode status has changed" }
        }
    }

    override suspend fun saveProgress(seriesId: String, season: Int, episode: Int, minutes: Int) =
        updateEpisode(seriesId, season, episode, minutes, null)

    private suspend fun updateEpisode(
        seriesId: String, season: Int, episode: Int, minutes: Int, watch: WatchDraft?,
    ): Unit = withContext(Dispatchers.IO) {
        require(season >= 0 && episode > 0 && minutes >= 0)
        queries.transaction {
            queries.ensureSeason(Uuid.random().toString(), seriesId, season.toLong())
            val seasonId = queries.seasonId(seriesId, season.toLong()).executeAsOne()
            queries.ensureEpisode(Uuid.random().toString(), seasonId, episode.toLong())
            val episodeId = queries.episodeId(seasonId, episode.toLong()).executeAsOne()
            queries.setEpisodePosition(minutes.toLong(), episodeId)
            if (watch != null) {
                queries.recordViewing(Uuid.random().toString(), episodeId, watch.date?.toString(), watch.note)
            }
        }
    }
}
