package app.momently

import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.*
import org.jetbrains.compose.resources.StringResource

internal data class SourceResults(val matches: List<EntrySuggestion>, val error: StringResource? = null)

// Keep provider order independent of network completion order. IDs are only unique within a source.
internal suspend fun MetadataService.searchSelected(
    providers: List<ProviderId>, kind: MediaKind, query: String, language: String,
): SourceResults = coroutineScope {
    val batches = providers.map { provider ->
        async {
            try {
                if (provider == ProviderId.TMDB && !hasTmdbToken()) return@async null
                suspend fun results(locale: String) = if (provider == ProviderId.STEAM && kind == MediaKind.GAME)
                    searchSteamGames(query, locale).map { EntrySuggestion(it) }
                else suggestions(provider, kind, query, locale)
                var matches = results(language)
                if (matches.isEmpty() && provider in listOf(ProviderId.TMDB, ProviderId.WIKIDATA, ProviderId.STEAM)) {
                    val fallback = if (language.startsWith("zh")) "en" else "zh"
                    matches = results(fallback)
                }
                SourceResults(matches.distinctBy { it.candidate.externalId })
            } catch (c: CancellationException) {
                throw c
            } catch (_: ProviderAccessException) {
                SourceResults(emptyList(), Res.string.metadata_token_error)
            } catch (_: ProviderBusyException) {
                SourceResults(emptyList(), Res.string.metadata_busy)
            } catch (_: Exception) {
                SourceResults(emptyList(), Res.string.metadata_search_failed)
            }
        }
    }.awaitAll().filterNotNull()
    val matches = batches.flatMap { it.matches }
    val failure = batches.firstNotNullOfOrNull { it.error }
    SourceResults(matches, when {
        batches.isEmpty() && ProviderId.TMDB in providers -> Res.string.tmdb_setup
        failure != null && matches.isNotEmpty() -> Res.string.data_partial
        else -> failure
    })
}
