package app.momently.data.providers

import app.momently.media.*
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.*
import kotlin.math.roundToInt

internal val tmdbPoster = Regex("https://image[.]tmdb[.]org/t/p/w342/[A-Za-z0-9_-]{1,120}[.](?:jpg|png)")

private fun JsonObject.posterUrl() =
    ("https://image.tmdb.org/t/p/w342" + field("poster_path")).takeIf(tmdbPoster::matches)

internal class TmdbProvider(
    private val http: ProviderTransport,
    private val token: suspend () -> String,
) : MetadataProvider {
    override val id = ProviderId.TMDB

    override suspend fun search(kind: MediaKind, query: String, language: String): List<MetadataCandidate> {
        require(query.isNotBlank() && query.length <= 256)
        val locale = if (language.startsWith("zh", true)) "zh-CN" else "en-US"
        val key = token()
        return tmdbGate.read {
            http.tmdb(kind, mapOf("query" to query, "language" to locale, "include_adult" to "false"), key)
        }.results("results").mapNotNull { it.candidate(kind, locale, null) }
            .distinctBy { it.externalId }.take(12).toList()
    }

    private suspend fun localizedPoster(kind: MediaKind, id: String, language: String, key: String): String? {
        val item = tmdbGate.read { http.tmdb(kind, mapOf("language" to language), key, id) }.jsonObject
        return item.takeIf { it.field("id") == id && it.field("adult") != "true" }?.posterUrl()
    }

    private fun alternate(language: String) = if (language == "zh-CN") "en-US" else "zh-CN"

    suspend fun poster(kind: MediaKind, id: String, language: String): String? {
        require(language in listOf("zh-CN", "en-US"))
        val key = token()
        return localizedPoster(kind, id, language, key) ?: localizedPoster(kind, id, alternate(language), key)
    }

    suspend fun details(kind: MediaKind, selected: MetadataCandidate): MetadataCandidate {
        require(selected.provider == id && selected.language in listOf("zh-CN", "en-US"))
        val key = token()
        val item = tmdbGate.read {
            http.tmdb(kind, mapOf("language" to selected.language, "append_to_response" to "credits,alternative_titles,external_ids"), key, selected.externalId)
        }.jsonObject
        require(item.field("id") == selected.externalId)
        val details = checkNotNull(item.candidate(kind, selected.language, selected))
        require(details.sourceUrl == selected.sourceUrl)
        if (details.imageUrl != null) return details

        // Only the default poster may be cached. Keep all text from the requested locale.
        val poster = try {
            localizedPoster(kind, selected.externalId, alternate(selected.language), key)
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
            null
        }
        return details.copy(imageUrl = poster)
    }

    suspend fun gallery(kind: MediaKind, item: MetadataCandidate) = http.tmdbGallery(token(), kind, item)
    suspend fun season(item: MetadataCandidate, season: ScreenSeason) = http.tmdbSeasonDetails(token(), item, season)
    suspend fun picture(image: ScreenImage): Artwork {
        token()
        return http.tmdbPicture(image)
    }

    private fun JsonObject.candidate(kind: MediaKind, locale: String, previous: MetadataCandidate?): MetadataCandidate? {
        if (field("adult") == "true") return null
        val key = field("id").takeIf { it.matches(Regex("[1-9][0-9]{0,17}")) } ?: return null
        val tv = kind == MediaKind.SERIES
        val path = if (tv) "tv" else "movie"
        val name = if (tv) "name" else "title"
        val prior = previous?.screen
        val original = field("original_$name").plain().ifBlank { prior?.original.orEmpty() }
        val title = field(name).plain().ifBlank { previous?.title ?: original }.ifBlank { return null }
        val rawDate = field(if (tv) "first_air_date" else "release_date")
        val date = runCatching { LocalDate.parse(rawDate) }.getOrNull()?.takeIf { it.year in 1..9999 }
        val votes = field("vote_count").toIntOrNull()?.coerceAtLeast(0) ?: prior?.votes ?: 0
        val score = if (votes == 0) null else field("vote_average").toDoubleOrNull()
            ?.takeIf { it in 0.0..10.0 }?.let { (it * 10).roundToInt() } ?: prior?.scoreTenths
        val credits = this["credits"] as? JsonObject ?: JsonObject(emptyMap())
        fun JsonObject.names(key: String, directors: Boolean = false) = (get(key) as? JsonArray).orEmpty()
            .filterIsInstance<JsonObject>().filter { !directors || it.field("job") == "Director" }
            .map { it.field("name").plain() }.filter(String::isNotBlank).distinct().take(8).joinToString(" / ")
        fun positive(key: String) = field(key).toIntOrNull()?.takeIf { it > 0 }
        val runtime = if (tv) (this["episode_run_time"] as? JsonArray)?.firstOrNull()
            ?.let { (it as? JsonPrimitive)?.intOrNull }?.takeIf { it > 0 } else positive("runtime")
        val ids = this["external_ids"] as? JsonObject
        val info = ScreenInfo(
            original, date?.toString() ?: prior?.date.orEmpty(), votes, score, names("genres"),
            if (tv) names("created_by") else credits.names("crew", true), credits.names("cast"), runtime,
            names("production_countries").ifBlank {
                (this["origin_country"] as? JsonArray).orEmpty().filterIsInstance<JsonPrimitive>()
                    .mapNotNull { it.contentOrNull }.take(8).joinToString(" / ")
            }, field("original_language").plain().ifBlank { prior?.language.orEmpty() },
            positive("number_of_seasons"), positive("number_of_episodes"), previous != null,
            tmdbAliases(tv, title), ids?.field("imdb_id")?.takeIf { it.matches(Regex("tt[0-9]{1,18}")) }.orEmpty(),
            ids?.field("tvdb_id")?.takeIf { tv && it.matches(Regex("[1-9][0-9]{0,17}")) }.orEmpty(),
            if (tv) tmdbSeasons() else emptyList(),
        )
        return MetadataCandidate(id, key, title, field("overview").plain().ifBlank { previous?.description.orEmpty() },
            locale, "https://www.themoviedb.org/$path/$key", posterUrl() ?: previous?.imageUrl, info)
    }
}
