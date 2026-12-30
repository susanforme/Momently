package app.momently.data.providers

import app.momently.media.*
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.*

private const val CDN = "https://image.tmdb.org/t/p/"
private val path = Regex("/[A-Za-z0-9_-]{1,120}[.](?:jpg|png)")
private val preview = Regex("https://image[.]tmdb[.]org/t/p/w[1-9][0-9]{1,2}" + path.pattern)
private val numeric = Regex("[1-9][0-9]{0,17}")

private fun JsonObject.objects(name: String) = (get(name) as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

internal fun JsonObject.tmdbAliases(tv: Boolean, title: String) = (get("alternative_titles") as? JsonObject)
    ?.objects(if (tv) "results" else "titles").orEmpty().map { it.field("title").plain().take(256) }
    .filter { it.isNotEmpty() && it != title }.distinct().take(48)

internal fun JsonObject.tmdbSeasons(): List<ScreenSeason> = objects("seasons").mapNotNull {
    val id = it.field("id").takeIf(numeric::matches) ?: return@mapNotNull null
    val number = it.field("season_number").toIntOrNull()?.takeIf { n -> n in 0..9999 } ?: return@mapNotNull null
    ScreenSeason(id, number, it.field("name").plain(), it.field("episode_count").toIntOrNull()?.takeIf { n -> n >= 0 })
}.distinctBy { it.externalId }.sortedBy { it.number }

private fun MetadataCandidate.checkSource(kind: MediaKind) {
    val segment = when (kind) {
        MediaKind.MOVIE -> "movie"
        MediaKind.SERIES -> "tv"
        else -> throw IllegalArgumentException()
    }
    require(provider == ProviderId.TMDB && language in setOf("zh-CN", "en-US") && numeric.matches(externalId))
    require(sourceUrl == "https://www.themoviedb.org/$segment/$externalId")
}

private class ImageSizes(private val config: JsonObject) {
    init { require(config.field("secure_base_url") == CDN) }

    fun url(role: ArtworkRole, file: String): String? {
        if (!path.matches(file)) return null
        val type = when (role) {
            ArtworkRole.COVER -> "poster"
            ArtworkRole.BACKDROP -> "backdrop"
            ArtworkRole.LOGO -> "logo"
            ArtworkRole.SCREENSHOT -> "still"
            else -> return null
        }
        val target = if (role == ArtworkRole.BACKDROP) 780 else 342
        val width = (config[type + "_sizes"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf { size -> size.startsWith('w') }
                ?.drop(1)?.toIntOrNull()?.takeIf { pixels -> pixels in 10..target } }.maxOrNull() ?: return null
        return CDN + "w" + width + file
    }
}

private suspend fun ProviderTransport.sizes(key: String) =
    ImageSizes(tmdbGate.read { tmdbConfiguration(key) }.jsonObject.getValue("images").jsonObject)

internal suspend fun ProviderTransport.tmdbGallery(
    key: String, kind: MediaKind, item: MetadataCandidate,
): List<ScreenImage> {
    item.checkSource(kind)
    val root = tmdbGate.read { tmdb(kind, emptyMap(), key, item.externalId, images = true) }.jsonObject
    require(root.field("id") == item.externalId)
    val sizes = sizes(key)
    val language = item.language.substringBefore('-')
    return listOf("posters" to ArtworkRole.COVER, "backdrops" to ArtworkRole.BACKDROP, "logos" to ArtworkRole.LOGO)
        .flatMap { (name, role) ->
            root.objects(name).mapNotNull { row ->
                val url = sizes.url(role, row.field("file_path")) ?: return@mapNotNull null
                val locale = row.field("iso_639_1").takeIf { it.matches(Regex("[a-z]{2}")) } ?: "und"
                val width = row.field("width").toIntOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
                val height = row.field("height").toIntOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
                ScreenImage(role, locale, width, height, url, item.sourceUrl)
            }.distinctBy { it.url }.sortedBy { when (it.language) { language -> 0; "und" -> 1; else -> 2 } }
        }
}

internal suspend fun ProviderTransport.tmdbSeasonDetails(
    key: String, item: MetadataCandidate, season: ScreenSeason,
): ScreenSeasonDetails {
    item.checkSource(MediaKind.SERIES)
    require(season in item.screen?.seasonIndex.orEmpty())
    val result = tmdbGate.read {
        tmdb(MediaKind.SERIES, mapOf("language" to item.language), key, item.externalId, season = season.number)
    }.jsonObject
    require(result.field("id") == season.externalId && result.field("season_number") == season.number.toString())
    val rows = result.results("episodes").toList()
    val sizes = if (rows.any { path.matches(it.field("still_path")) }) sizes(key) else null
    val episodes = rows.mapNotNull { row ->
        if (row.field("season_number") != season.number.toString() ||
            row.field("show_id").let { it.isNotEmpty() && it != item.externalId }) return@mapNotNull null
        val id = row.field("id").takeIf(numeric::matches) ?: return@mapNotNull null
        val number = row.field("episode_number").toIntOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
        val date = runCatching { LocalDate.parse(row.field("air_date")) }.getOrNull()?.takeIf { it.year in 1..9999 }
        val still = sizes?.url(ArtworkRole.SCREENSHOT, row.field("still_path"))?.let {
            ScreenImage(ArtworkRole.SCREENSHOT, "und", null, null, it,
                item.sourceUrl + "/season/" + season.number + "/episode/" + number)
        }
        fun names(group: String) = row.objects(group).filter { group != "crew" || it.field("job") == "Director" }
            .map { it.field("name").plain() }.filter(String::isNotBlank).distinct().take(8).joinToString(" / ")
        ScreenEpisode(id, number, row.field("name").plain(), date, row.field("overview").plain(),
            row.field("runtime").toIntOrNull()?.takeIf { it > 0 }, names("crew"), names("guest_stars"), still)
    }
    // Do not hand an ambiguous provider number to the matching layer.
    val ids = episodes.groupingBy { it.externalId }.eachCount()
    val numbers = episodes.groupingBy { it.number }.eachCount()
    val safe = episodes.filter { ids[it.externalId] == 1 && numbers[it.number] == 1 }.sortedBy { it.number }
    return ScreenSeasonDetails(item.externalId, season, result.field("overview").plain(), safe, rows.size - safe.size)
}

internal suspend fun ProviderTransport.tmdbPicture(image: ScreenImage): Artwork {
    require(preview.matches(image.url))
    val data = cover(image.url)
    return inspectArtwork(data.bytes, ArtworkSource.TMDB, image.url).copy(expiresAtMillis = data.expiresAt)
}
