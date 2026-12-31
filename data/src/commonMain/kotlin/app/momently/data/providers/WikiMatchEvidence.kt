package app.momently.data.providers

import app.momently.media.MediaKind
import app.momently.media.WikiMatchEvidence
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.*

// Direct P31 values only. A franchise, book, TV episode or soundtrack can have the same label.
private val supportedTypes = mapOf(
    MediaKind.MOVIE to setOf("Q11424", "Q20650540", "Q202866", "Q93204", "Q506240", "Q24862", "Q29168811", "Q24869"),
    MediaKind.SERIES to setOf("Q5398426", "Q581714", "Q1259759", "Q63952888", "Q117467246"),
    MediaKind.GAME to setOf("Q7889"),
)
private val itemKey = Regex("Q[1-9][0-9]{0,17}")
private val externalKey = Regex("[1-9][0-9]{0,17}")
private val yearStamp = Regex("[+]([0-9]{4})-([0-9]{2})-([0-9]{2})T00:00:00Z")

internal suspend fun loadWikiMatchEvidence(
    http: MetadataHttp, kind: MediaKind, ids: List<String>,
): Map<String, WikiMatchEvidence> {
    require(kind in supportedTypes && ids.size <= 12 && ids.all(itemKey::matches))
    val result = mutableMapOf<String, WikiMatchEvidence>()

    suspend fun read(keys: List<String>) {
        val entities = try {
            wikiEntities(http, keys, "claims", listOf("en"))
        } catch (size: MetadataResponseTooLarge) {
            // Preserve the transport bound. A single unreadable candidate must not create false uniqueness.
            if (keys.size == 1) throw size
            read(keys.take(keys.size / 2))
            read(keys.drop(keys.size / 2))
            return
        }
        for (id in keys) {
            val item = entities[id] as? JsonObject ?: continue
            if (item.field("id") != id || item.field("type") != "item") continue
            val claims = item["claims"] as? JsonObject ?: continue
            val types = claims.valuesFor("P31", "wikibase-item", "wikibase-entityid")
                .mapNotNull { (it as? JsonObject)?.field("id") }.toSet()
            if (types.none { it in supportedTypes.getValue(kind) }) continue
            val year = claims.year("P577") ?: if (kind == MediaKind.SERIES) claims.year("P580") else null
            result[id] = when (kind) {
                MediaKind.MOVIE -> WikiMatchEvidence(year, tmdbIds = claims.ids("P4947"))
                MediaKind.SERIES -> WikiMatchEvidence(
                    year, tmdbIds = claims.ids("P4983"), tvMazeIds = claims.ids("P8600"),
                )
                MediaKind.GAME -> WikiMatchEvidence(year, steamIds = claims.ids("P1733").filter { it.toUIntOrNull() != null })
                MediaKind.MUSIC -> error("Unsupported kind")
            }
        }
    }

    for (batch in ids.distinct().chunked(4)) read(batch)
    return result
}

private fun JsonObject.valuesFor(key: String, datatype: String, type: String) =
    (get(key) as? JsonArray).orEmpty().mapNotNull {
        val row = it as? JsonObject ?: return@mapNotNull null
        if (row.field("rank") !in listOf("preferred", "normal")) return@mapNotNull null
        val snak = row["mainsnak"] as? JsonObject ?: return@mapNotNull null
        val data = snak["datavalue"] as? JsonObject ?: return@mapNotNull null
        if (snak.field("snaktype") == "value" && snak.field("property") == key &&
            snak.field("datatype") == datatype && data.field("type") == type
        ) data["value"] else null
    }

private fun JsonObject.ids(key: String) =
    valuesFor(key, "external-id", "string").mapNotNull {
        (it as? JsonPrimitive)?.takeIf { value -> value.isString }?.content?.takeIf(externalKey::matches)
    }.distinct()

private fun JsonObject.year(key: String) =
    valuesFor(key, "time", "time").mapNotNull {
        val date = it as? JsonObject ?: return@mapNotNull null
        if (date.field("calendarmodel") != "http://www.wikidata.org/entity/Q1985727" ||
            date.field("before") != "0" || date.field("after") != "0"
        ) return@mapNotNull null
        val stamp = yearStamp.matchEntire(date.field("time")) ?: return@mapNotNull null
        val (_, year, month, day) = stamp.groupValues
        val valid = when (date.field("precision")) {
            "9" -> month == "00" && day == "00"
            "10" -> month.toInt() in 1..12 && day == "00"
            "11" -> runCatching { LocalDate(year.toInt(), month.toInt(), day.toInt()) }.isSuccess
            else -> false
        }
        year.toInt().takeIf { valid && it > 0 }
    }.minOrNull()
