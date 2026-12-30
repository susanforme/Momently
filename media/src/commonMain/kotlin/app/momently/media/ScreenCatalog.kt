package app.momently.media

import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable

@Serializable
data class ScreenSeason(
    val externalId: String,
    val number: Int,
    val title: String,
    val episodes: Int?,
)

/** Read-only alternatives. The URL requests a bounded preview, not the original. */
data class ScreenImage(
    val role: ArtworkRole,
    val language: String,
    val width: Int?,
    val height: Int?,
    val url: String,
    val sourceUrl: String,
) {
    val canPersist: Boolean get() = false
}

data class ScreenEpisode(
    val externalId: String,
    val number: Int,
    val title: String,
    val airedOn: LocalDate?,
    val overview: String,
    val minutes: Int?,
    val directors: String,
    val guests: String,
    val still: ScreenImage?,
)

data class ScreenSeasonDetails(
    val showId: String,
    val season: ScreenSeason,
    val overview: String,
    val episodes: List<ScreenEpisode>,
    val skipped: Int,
) {
    fun catalog() = EpisodeCatalog(ProviderId.TMDB, showId, episodes.map {
        CatalogEpisode(it.externalId, season.number, it.number, it.title, it.airedOn)
    }, skipped)
}
