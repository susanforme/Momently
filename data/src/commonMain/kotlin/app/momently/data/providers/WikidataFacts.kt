package app.momently.data.providers

import app.momently.media.GamePage
import app.momently.media.MediaKind
import app.momently.media.MetadataCandidate
import app.momently.media.ProviderBusyException
import app.momently.media.ProviderId
import app.momently.media.WikiFacts
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.*

// Only item IDs leave the device. Batch related labels within the ordinary API limit.
private val wikiKey = Regex("Q[1-9][0-9]{0,17}")
private fun JsonElement?.text() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
private fun String.cleaned() = trim().takeIf { it.isNotEmpty() && it.length <= 256 && it.none(Char::isISOControl) }

// Request a script-specific label first. Generic zh can be written in either script.
private fun labelLanguages(language: String) = if (language.substringBefore('-').equals("zh", true))
    listOf("zh-hans", "zh-cn", "zh", "en", "mul") else listOf("en", "mul", "zh-hans", "zh-cn", "zh")

internal suspend fun loadWikiFacts(http: MetadataHttp, kind: MediaKind, itemId: String, language: String): WikiFacts {
    require(kind == MediaKind.MOVIE || kind == MediaKind.GAME)
    require(wikiKey.matches(itemId))
    val game = kind == MediaKind.GAME
    val languages = labelLanguages(language)
    val entity = wikiEntities(http, listOf(itemId), "claims", languages)[itemId] as? JsonObject
    check(entity?.get("id").text() == itemId)
    val claims = checkNotNull(entity?.get("claims") as? JsonObject)

    fun values(key: String): List<JsonElement> = (claims[key] as? JsonArray).orEmpty().mapNotNull {
        val row = it as? JsonObject ?: return@mapNotNull null
        if (row["rank"].text() !in listOf("normal", "preferred")) return@mapNotNull null
        val snak = row["mainsnak"] as? JsonObject ?: return@mapNotNull null
        if (snak["property"].text() != key || snak["snaktype"].text() != "value") return@mapNotNull null
        (snak["datavalue"] as? JsonObject)?.get("value")
    }
    fun ids(key: String, limit: Int) = values(key).mapNotNull {
        (it as? JsonObject)?.get("id").text()?.takeIf(wikiKey::matches)
    }.distinct().take(limit)

    val roles = if (game) mapOf("P178" to 6, "P123" to 6, "P400" to 30, "P136" to 8)
        else mapOf("P57" to 6, "P161" to 36, "P136" to 8)
    val refs = roles.mapValues { (key, limit) -> ids(key, limit) }
    val keys = refs.values.flatten().distinct()
    val labels = if (keys.isEmpty()) JsonObject(emptyMap()) else wikiEntities(http, keys, "labels", languages)
    fun names(key: String) = refs[key].orEmpty().mapNotNull { id ->
        val row = labels[id] as? JsonObject ?: return@mapNotNull null
        if (row["id"].text() != id) return@mapNotNull null
        val terms = row["labels"] as? JsonObject ?: return@mapNotNull null
        languages.firstNotNullOfOrNull { lang -> (terms[lang] as? JsonObject)?.get("value").text()?.cleaned() }
    }.distinct()
    val dates = values("P577").mapNotNull { value ->
        val time = value as? JsonObject ?: return@mapNotNull null
        val stamp = time["time"].text() ?: return@mapNotNull null
        if (time["precision"]?.toString() != "11" || !stamp.matches(Regex("[+]([0-9]{4}-[0-9]{2}-[0-9]{2})T00:00:00Z")) ||
            time["calendarmodel"].text() != "http://www.wikidata.org/entity/Q1985727" ||
            time["before"]?.toString() != "0" || time["after"]?.toString() != "0"
        ) return@mapNotNull null
        runCatching { LocalDate.parse(stamp.substring(1, 11)) }.getOrNull()?.takeIf { it.year > 0 }
    }.distinct().sorted().take(30)
    val pages = if (!game) emptyList() else listOf("P1733" to GamePage.Steam, "P5794" to GamePage.Igdb).flatMap { (key, page) ->
        values(key).mapNotNull { value ->
            val raw = value.text() ?: return@mapNotNull null
            page.resolve(raw)?.takeIf { it.externalId == raw }
        }.distinct().take(12)
    }
    return WikiFacts(
        originalTitles = values("P1476").mapNotNull { (it as? JsonObject)?.get("text").text()?.cleaned() }.distinct().take(12),
        genres = names("P136"), developers = names("P178"), publishers = names("P123"),
        platforms = names("P400"), dates = dates, directors = names("P57"), cast = names("P161"), gamePages = pages,
    )
}

// The search index can lag edits. Only return candidates whose current statement is an exact match.
internal suspend fun loadWikiGames(
    http: MetadataHttp, page: MetadataCandidate, language: String,
): List<MetadataCandidate> {
    val property = when (page.provider) {
        ProviderId.STEAM -> "P1733"
        ProviderId.IGDB -> "P5794"
        else -> throw IllegalArgumentException("Unsupported game page")
    }
    require(GamePage.forProvider(page.provider)?.resolve(page.externalId) == page)
    val result = wikiSearch(http, mapOf(
        "action" to "query", "list" to "search", "srsearch" to "haswbstatement:$property=" + page.externalId,
        "srnamespace" to "0", "srprop" to "", "srlimit" to "5", "format" to "json",
    )).jsonObject
    val problem = result["error"] as? JsonObject
    if (problem?.get("code").text() in setOf("maxlag", "ratelimited")) throw ProviderBusyException()
    check(problem == null)
    val hits = checkNotNull(result["query"]?.jsonObject?.get("search") as? JsonArray)
    val ids = hits.mapNotNull { hit ->
        val row = hit as? JsonObject ?: return@mapNotNull null
        if (row["ns"]?.toString() != "0") return@mapNotNull null
        row["title"].text()?.takeIf(wikiKey::matches)
    }.distinct().take(5)
    if (ids.isEmpty()) return emptyList()

    // Wikidata uses 'mul' for names common to several languages, including many game titles.
    val locales = labelLanguages(language)
    val entities = wikiEntities(http, ids, "claims|labels|descriptions", locales)
    return ids.mapNotNull { id ->
        val item = entities[id] as? JsonObject ?: return@mapNotNull null
        if (item["type"].text() != "item" || item["id"].text() != id) return@mapNotNull null
        val statements = (item["claims"] as? JsonObject)?.get(property) as? JsonArray ?: return@mapNotNull null
        val matches = statements.any { statement ->
            val row = statement as? JsonObject ?: return@any false
            if (row["rank"].text() !in listOf("preferred", "normal")) return@any false
            val snak = row["mainsnak"] as? JsonObject ?: return@any false
            val data = snak["datavalue"] as? JsonObject ?: return@any false
            snak["property"].text() == property && snak["snaktype"].text() == "value" &&
                snak["datatype"].text() == "external-id" && data["type"].text() == "string" &&
                data["value"].text() == page.externalId
        }
        if (!matches) return@mapNotNull null
        fun localized(key: String): Pair<String, String>? {
            val terms = item[key] as? JsonObject ?: return null
            return locales.firstNotNullOfOrNull { locale ->
                val term = terms[locale] as? JsonObject
                term?.get("value").text()?.cleaned()?.let { locale to it }
            }
        }
        val (locale, title) = localized("labels") ?: return@mapNotNull null
        MetadataCandidate(ProviderId.WIKIDATA, id, title, localized("descriptions")?.second.orEmpty(),
            locale, "https://www.wikidata.org/wiki/$id")
    }
}
