package app.momently.media

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable

enum class EpisodeOrder { BROADCAST, SPECIAL, DVD }

private val mappingIdentifier = Regex("[A-Za-z0-9_.:-]{1,128}")

/** Source scope identifies a show in one catalog (including instance/account when applicable). */
@Serializable
data class EpisodeMappingKey(val source: String, val scope: String, val order: EpisodeOrder, val id: String) {
    init { require(listOf(source, scope, id).all(mappingIdentifier::matches)) }
}

/** Opaque artwork references are resolved by the owning service. Never store paths or bearer URLs. */
@Serializable
data class EpisodeFacts(
    val title: String = "", val original: String = "", val synopsis: String = "",
    val credits: String = "", val date: LocalDate? = null, val imageRef: String? = null,
) {
    init {
        require(title.length <= 512 && original.length <= 512 && synopsis.length <= 8192 && credits.length <= 2048)
        require(imageRef == null || mappingIdentifier.matches(imageRef))
        require(date == null || date.year in 1..9999)
    }
}

@Serializable
data class EpisodeCandidate(
    val key: EpisodeMappingKey,
    val season: Int,
    val number: Int,
    val facts: EpisodeFacts = EpisodeFacts(),
    val seasonFacts: EpisodeFacts = EpisodeFacts(),
) {
    init {
        require(number > 0 && season >= 0)
        require(key.order != EpisodeOrder.SPECIAL || season == 0)
    }
}

data class EpisodeMapping(val candidate: EpisodeCandidate, val localEpisodeIds: Set<String>)

interface EpisodeMappings {
    fun observe(seriesId: String): Flow<List<EpisodeMapping>>

    /** Replace the complete set for one source identity. Empty targets unlink. */
    suspend fun apply(
        seriesId: String, candidate: EpisodeCandidate, localEpisodeIds: Set<String>, expected: EpisodeMapping?,
    )

    fun artwork(key: EpisodeMappingKey, reference: String): Flow<Artwork?> = flowOf(null)
}

fun CatalogEpisode.asMapping(catalog: EpisodeCatalog) = EpisodeCandidate(
    EpisodeMappingKey(catalog.provider.name, catalog.showId,
        if (season == 0) EpisodeOrder.SPECIAL else EpisodeOrder.BROADCAST, externalId),
    season, number, EpisodeFacts(title = title, date = airedOn),
)

data class EpisodeMatch(
    val season: Int, val episode: SeriesEpisode, val identity: Boolean,
    val title: Boolean, val date: Boolean, val number: Boolean,
) {
    internal val score get() = (if (identity) 8 else 0) + (if (title) 4 else 0) +
        (if (date) 2 else 0) + (if (number) 1 else 0)
}

data class EpisodeComparison(val matches: List<EpisodeMatch>, val suggested: Set<String>, val ambiguous: Boolean)

/** Rank hints but never approve a numbering change or rewrite viewing history. */
fun SeriesEntry.compareEpisode(candidate: EpisodeCandidate, mappings: List<EpisodeMapping>): EpisodeComparison {
    val saved = mappings.firstOrNull { it.candidate.key == candidate.key }
    val labels = listOf(candidate.facts.title, candidate.facts.original).map(String::trim).filter(String::isNotEmpty)
    val matches = seasons.flatMap { season ->
        season.episodes.map { local ->
            val origin = local.origin
            val exact = saved?.localEpisodeIds?.contains(local.id) ?: (origin != null &&
                origin.provider.name == candidate.key.source && origin.showId == candidate.key.scope &&
                origin.externalId == candidate.key.id && candidate.key.order != EpisodeOrder.DVD)
            EpisodeMatch(season.number, local, exact,
                labels.any { it.equals(local.title.trim(), true) },
                local.airedOn != null && local.airedOn == candidate.facts.date,
                season.number == candidate.season && local.number == candidate.number)
        }
    }.sortedWith(compareByDescending<EpisodeMatch> { it.score }.thenBy { it.season }.thenBy { it.episode.number })
    val exact = matches.filter { it.identity }
    if (saved != null) return EpisodeComparison(matches, saved.localEpisodeIds, false)
    if (exact.size == 1) return EpisodeComparison(matches, setOf(exact.single().episode.id), false)
    val hints = matches.filter { it.score > 0 }
    val ambiguous = hints.size > 1 && (hints[0].score == hints[1].score ||
        hints.drop(1).any { (it.title && !hints[0].title) || (it.date && !hints[0].date) || (it.number && !hints[0].number) })
    val suggested = hints.firstOrNull()?.takeUnless { ambiguous }?.episode?.id
    return EpisodeComparison(matches, setOfNotNull(suggested), ambiguous)
}
