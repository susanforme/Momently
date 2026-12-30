package app.momently.data

import app.momently.data.providers.isTvMazeId
import app.momently.db.MomentlyDatabase
import app.momently.media.EpisodeCatalog
import app.momently.media.ProviderId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlin.uuid.Uuid

internal suspend fun MomentlyDatabase.appendCatalogEpisodes(
    seriesId: String, catalog: EpisodeCatalog, selectedIds: Set<String>,
): Int = withContext(Dispatchers.IO) {
    val selected = selectedIds.toSet()
    require(selected.isNotEmpty() && catalog.provider == ProviderId.TVMAZE && catalog.showId.isTvMazeId())
    val rows = catalog.episodes.filter { it.externalId in selected }
    require(rows.size == selected.size && rows.map { it.externalId }.toSet() == selected)
    require(rows.distinctBy { it.season to it.number }.size == selected.size)
    require(rows.all { row ->
        row.season > 0 && row.number > 0 && row.externalId.isTvMazeId() && row.title.isNotBlank() &&
            row.title.length <= 512 && row.title.none(Char::isISOControl) &&
            (row.airedOn?.year ?: 1) in 1..9999
    })
    transaction {
        check(seriesQueries.activeSeries(seriesId).executeAsOneOrNull() != null)
        check(episodeSourcesQueries.currentCatalog(seriesId).executeAsOneOrNull() == catalog.showId)
        check(episodeSourcesQueries.seriesSources(seriesId).executeAsList().none { it in selected })
        check(episodeMappingQueries.linkedAirIds(seriesId, catalog.provider.name, catalog.showId)
            .executeAsList().none { it in selected })
        rows.groupBy { it.season }.forEach { (number, season) ->
            seriesQueries.ensureSeason(Uuid.random().toString(), seriesId, number.toLong())
            val seasonId = seriesQueries.seasonId(seriesId, number.toLong()).executeAsOne()
            for (episode in season) {
                val id = Uuid.random().toString()
                // INSERT OR IGNORE checks the current numbering, including rows added since preview.
                check(seriesQueries.ensureEpisode(id, seasonId, episode.number.toLong()).value == 1L)
                episodeDetailsQueries.saveEpisodeInfo(id, episode.title.trim(), episode.airedOn?.toString())
                episodeSourcesQueries.insertEpisodeSource(id, catalog.showId, episode.externalId)
            }
        }
    }
    rows.size
}
