package app.momently.data.providers

import app.momently.media.CatalogEpisode
import app.momently.media.EpisodeCatalog
import app.momently.media.ProviderId
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal fun String.isTvMazeId() = toLongOrNull()?.let { it > 0 && it.toString() == this } == true

internal suspend fun tvMazeEpisodes(http: MetadataHttp, showId: String): EpisodeCatalog {
    require(showId.isTvMazeId())
    val response = tvMazeEpisodeList(http, showId)
    require(response is JsonArray)
    val valid = response.mapNotNull { value ->
        val row = value as? JsonObject ?: return@mapNotNull null
        if (row["type"] != JsonPrimitive("regular")) return@mapNotNull null
        val id = row.positive("id") ?: return@mapNotNull null
        val season = row.positive("season")?.toIntOrNull() ?: return@mapNotNull null
        val episode = row.positive("number")?.toIntOrNull() ?: return@mapNotNull null
        val title = row.text("name")?.trim()?.takeIf {
            it.length in 1..512 && it.none(Char::isISOControl)
        } ?: return@mapNotNull null
        val aired = when (row["airdate"]) {
            null, JsonNull, JsonPrimitive("") -> null
            else -> {
                val date = row.text("airdate") ?: return@mapNotNull null
                runCatching { LocalDate.parse(date) }.getOrNull()?.takeIf { it.year in 1..9999 }
                    ?: return@mapNotNull null
            }
        }
        CatalogEpisode(id, season, episode, title, aired)
    }
    // Do not resolve conflicting rows by order. Exclude every candidate sharing either identity.
    val byId = valid.groupingBy { it.externalId }.eachCount()
    val byNumber = valid.groupingBy { it.season to it.number }.eachCount()
    val unique = valid.filter { byId[it.externalId] == 1 && byNumber[it.season to it.number] == 1 }
        .sortedWith(compareBy({ it.season }, { it.number }))
    return EpisodeCatalog(ProviderId.TVMAZE, showId, unique, response.size - unique.size)
}

private fun JsonObject.positive(name: String) =
    (this[name] as? JsonPrimitive)?.takeUnless { it.isString }?.content?.takeIf { it.isTvMazeId() }

private fun JsonObject.text(name: String) =
    (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
