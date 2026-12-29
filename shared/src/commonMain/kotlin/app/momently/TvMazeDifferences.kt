package app.momently

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import app.momently.media.CatalogEpisode
import app.momently.media.EpisodeCatalog
import app.momently.media.EpisodeOrigin
import app.momently.media.SeriesEntry
import app.momently.media.SeriesEpisode
import app.momently.resources.*
import org.jetbrains.compose.resources.stringResource

internal data class LocalNumbering(val season: Int, val episode: SeriesEpisode)

internal data class EpisodeDifference(
    val local: LocalNumbering,
    val numberChanged: Boolean,
    val titleChanged: Boolean,
    val identityChanged: Boolean,
    val occupiedBy: LocalNumbering?,
)

/** Compare within one local series. Neither a title nor an air date identifies an episode. */
internal class TvMazeComparison(entry: SeriesEntry, catalog: EpisodeCatalog) {
    val protectedIds: Set<String>
    val differences: Map<String, EpisodeDifference>
    val absent: Int

    init {
        val saved = entry.seasons.flatMap { season -> season.episodes.map { LocalNumbering(season.number, it) } }
        val slots = saved.associateBy { it.season to it.episode.number }
        val imported = saved.mapNotNull { item ->
            item.episode.origin?.takeIf { it.provider == catalog.provider }?.let { it.externalId to item }
        }.toMap()
        val blocked = mutableSetOf<String>()
        val changed = mutableMapOf<String, EpisodeDifference>()
        val returned = catalog.episodes.mapTo(mutableSetOf()) { it.externalId }
        absent = imported.count { (id, item) ->
            item.episode.origin?.showId == catalog.showId && id !in returned
        }
        for (row in catalog.episodes) {
            val occupant = slots[row.season to row.number]
            val local = imported[row.externalId] ?: occupant ?: continue
            blocked += row.externalId
            val episode = local.episode
            val moved = local.season != row.season || episode.number != row.number
            // A local progress placeholder can have no title. An explicitly cleared imported title is meaningful.
            val renamed = (episode.title.isNotBlank() || episode.origin != null) && episode.title.trim() != row.title.trim()
            val changedId = episode.origin != null &&
                episode.origin != EpisodeOrigin(catalog.provider, catalog.showId, row.externalId)
            if (moved || renamed || changedId) {
                changed[row.externalId] = EpisodeDifference(local, moved, renamed, changedId,
                    occupant?.takeIf { it.episode.id != episode.id })
            }
        }
        protectedIds = blocked
        differences = changed
    }
}

@Composable
internal fun TvMazeDifferenceSummary(comparison: TvMazeComparison) {
    if (comparison.differences.isNotEmpty()) {
        Text(stringResource(Res.string.maze_difference_summary, comparison.differences.size),
            Modifier.testTag("mazeDifferenceSummary"), style = MaterialTheme.typography.bodySmall)
    }
    if (comparison.absent > 0) {
        Text(stringResource(Res.string.maze_absent, comparison.absent),
            Modifier.testTag("mazeAbsent"), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
internal fun TvMazeComparedTitle(item: CatalogEpisode, difference: EpisodeDifference?) {
    val number = stringResource(Res.string.series_label, item.season, item.number)
    if (difference == null) {
        Text(number + " · " + item.title)
        return
    }
    val changes = listOfNotNull(
        if (difference.numberChanged) stringResource(Res.string.maze_number_changed) else null,
        if (difference.titleChanged) stringResource(Res.string.maze_title_changed) else null,
        if (difference.identityChanged) stringResource(Res.string.maze_identity_changed) else null,
    )
    Text(changes.joinToString(" · "), color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.labelLarge)
    Text("TVmaze · " + number + " · " + item.title + " (#" + item.externalId + ")")
    Text(stringResource(Res.string.maze_local, difference.local.label()),
        style = MaterialTheme.typography.bodySmall)
    difference.occupiedBy?.let {
        Text(stringResource(Res.string.maze_number_taken, it.label()), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun LocalNumbering.label(): String {
    val title = episode.title.ifBlank { stringResource(Res.string.maze_without_title) }
    val source = episode.origin?.let { " (#" + it.showId + " / #" + it.externalId + ")" }.orEmpty()
    return stringResource(Res.string.series_label, season, episode.number) + " · " + title + source
}
