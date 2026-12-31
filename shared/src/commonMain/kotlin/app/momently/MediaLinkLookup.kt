package app.momently

import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.CancellationException

/** Ask a fixed provider endpoint for an ID, never request or forward the pasted address. */
internal suspend fun MetadataService.lookupMediaLink(link: MediaLink, language: String): EntrySuggestion {
    val result = when (link.provider) {
        ProviderId.STEAM -> steamDetails(link.id, language)
        ProviderId.TVMAZE -> EntrySuggestion(tvMazeDetails(link.id))
        ProviderId.MUSICBRAINZ -> musicBrainzRecording(link.id)
        ProviderId.TMDB -> {
            if (!hasTmdbToken()) throw ProviderAccessException()
            val path = if (link.kind == MediaKind.MOVIE) "movie" else "tv"
            val locale = if (language.startsWith("zh", true)) "zh-CN" else "en-US"
            val page = MetadataCandidate(link.provider, link.id, "", "", locale,
                "https://www.themoviedb.org/$path/${link.id}")
            val details = tmdbDetails(link.kind, page)
            require(details.screen?.complete == true && details.sourceUrl == page.sourceUrl)
            EntrySuggestion(details)
        }
        else -> throw IllegalArgumentException()
    }
    require(result.candidate.provider == link.provider && result.candidate.externalId == link.id &&
        result.candidate.title.isNotBlank())
    return result
}

internal suspend fun MetadataService.linkResult(link: MediaLink, language: String): SourceResults = try {
    SourceResults(listOf(lookupMediaLink(link, language)))
} catch (e: CancellationException) {
    throw e
} catch (_: ProviderBusyException) {
    SourceResults(emptyList(), Res.string.metadata_busy)
} catch (_: ProviderAccessException) {
    SourceResults(emptyList(), if (link.provider == ProviderId.TMDB) Res.string.tmdb_setup else Res.string.link_unavailable)
} catch (_: Exception) {
    SourceResults(emptyList(), Res.string.link_unavailable)
}
