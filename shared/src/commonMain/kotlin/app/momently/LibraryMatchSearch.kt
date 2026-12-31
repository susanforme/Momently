package app.momently

import app.momently.data.MatchTarget
import app.momently.media.*

internal data class MatchPlan(val candidates: List<MetadataCandidate>, val automatic: Boolean = false)

// Do not strip numbers, punctuation, edition names or sequel markers.
private val titleSpaces = Regex("\\s+")
private fun String.matchKey() = trim().lowercase().replace(titleSpaces, " ")
    .replace("™", "").replace("®", "").trim()

private fun MetadataCandidate.matches(key: String): Boolean {
    if (title.matchKey() == key) return true
    val info = screen ?: return false
    return info.original.matchKey() == key || info.aliases.any { it.matchKey() == key }
}

private fun MetadataCandidate.year(): Int? = when (provider) {
    ProviderId.TVMAZE, ProviderId.FREETOGAME -> description.substringBefore(" · ").take(4).toIntOrNull()
    else -> screen?.date?.take(4)?.toIntOrNull()
}

private fun MatchTarget.byYear(
    exact: List<MetadataCandidate>, yearOf: (MetadataCandidate) -> Int?,
): MatchPlan {
    val compatible = exact.filter { year == null || yearOf(it) == null || yearOf(it) == year }
    return MatchPlan(compatible.ifEmpty { exact }, compatible.size == 1)
}

private suspend fun MetadataService.lookup(
    target: MatchTarget, provider: ProviderId, language: String,
): List<MetadataCandidate> {
    suspend fun query(locale: String) = if (provider == ProviderId.STEAM)
        searchSteamGames(target.title, locale) else search(provider, target.ref.kind, target.title, locale)
    val first = query(language)
    val results = if (first.isEmpty() && provider in listOf(ProviderId.TMDB, ProviderId.WIKIDATA, ProviderId.STEAM))
        query(if (language.startsWith("zh")) "en" else "zh") else first
    return results.filter { it.provider == provider && it.externalId.isNotBlank() && it.title.isNotBlank() }
        .distinctBy { it.externalId }.take(12)
}

// A verified Wikidata statement can identify a storefront even for a local translation
// that does not appear in the store's index. Never synthesize a link from a fuzzy title.
private suspend fun WikiMatchEvidence.catalogMatches(
    service: MetadataService,
    target: MatchTarget, providers: List<ProviderId>, language: String,
): MatchPlan? {
    val pages = when {
        target.ref.kind == MediaKind.GAME && ProviderId.STEAM in providers ->
            steamIds.mapNotNull { GamePage.Steam.resolve(it)?.copy(title = target.title) }
        target.ref.kind == MediaKind.SERIES && tvMazeIds.isNotEmpty() && ProviderId.TVMAZE in providers &&
            (tmdbIds.isEmpty() || ProviderId.TMDB !in providers ||
                providers.indexOf(ProviderId.TVMAZE) < providers.indexOf(ProviderId.TMDB)) ->
            tvMazeIds.map { id -> service.tvMazeDetails(id).also { require(it.provider == ProviderId.TVMAZE && it.externalId == id) } }
        target.ref.kind in listOf(MediaKind.MOVIE, MediaKind.SERIES) && ProviderId.TMDB in providers -> {
            val path = if (target.ref.kind == MediaKind.MOVIE) "movie" else "tv"
            val locale = if (language.startsWith("zh")) "zh-CN" else "en-US"
            tmdbIds.map { id -> MetadataCandidate(ProviderId.TMDB, id, target.title, "", locale,
                "https://www.themoviedb.org/$path/$id") }
        }
        else -> emptyList()
    }
    if (pages.isEmpty()) return null
    return target.byYear(pages) { year }
}

internal suspend fun MetadataService.findLibraryMatch(
    target: MatchTarget, providers: List<ProviderId>, language: String,
): MatchPlan {
    val kind = target.ref.kind
    val wikiId = target.wikiId
    if (wikiId != null && ProviderId.WIKIDATA in providers) {
        val evidence = wikiMatchEvidence(kind, listOf(wikiId))[wikiId]
        evidence?.catalogMatches(this, target, providers, language)?.let { return it }
    }
    val key = target.title.matchKey()
    if (key.isBlank() || target.title.length > 256) return MatchPlan(emptyList())
    val suggestions = mutableListOf<MetadataCandidate>()
    for (provider in providers) {
        if (provider == ProviderId.WIKIDATA && wikiId != null) continue
        val found = lookup(target, provider, language)
        if (found.isEmpty()) continue
        val exact = found.filter { it.matches(key) }
        if (provider == ProviderId.WIKIDATA) {
            // Search can return people, songs or books with exactly the same name.
            val pool = exact.ifEmpty { found.take(4) }
            val evidence = wikiMatchEvidence(kind, pool.map { it.externalId })
            val verified = pool.filter { it.externalId in evidence }
            if (exact.isEmpty() || verified.isEmpty()) {
                suggestions += verified
                continue
            }
            val plan = target.byYear(verified) { evidence[it.externalId]?.year }
            if (plan.automatic) {
                val facts = evidence.getValue(plan.candidates.single().externalId)
                facts.catalogMatches(this, target, providers, language)?.let { return it }
            }
            return plan
        }
        if (exact.isNotEmpty()) {
            val plan = target.byYear(exact) { it.year() }
            // Do not silently add a second identity to an existing Wikidata link without a verified cross-ID.
            return if (wikiId == null) plan else plan.copy(automatic = false)
        }
        suggestions += found.take(4)
    }
    return MatchPlan(suggestions)
}
