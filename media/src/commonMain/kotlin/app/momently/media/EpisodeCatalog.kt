package app.momently.media

import kotlinx.datetime.LocalDate

/** The source of a particular episode survives changes to the current series link. */
data class EpisodeOrigin(val provider: ProviderId, val showId: String, val externalId: String)

data class CatalogEpisode(
    val externalId: String,
    val season: Int,
    val number: Int,
    val title: String,
    val airedOn: LocalDate?,
)

data class EpisodeCatalog(
    val provider: ProviderId,
    val showId: String,
    val episodes: List<CatalogEpisode>,
    val skipped: Int,
)
