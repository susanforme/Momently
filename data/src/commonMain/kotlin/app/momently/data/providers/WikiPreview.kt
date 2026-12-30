package app.momently.data.providers

import app.momently.media.Artwork
import app.momently.media.ArtworkSource
import app.momently.media.inspectArtwork
import io.ktor.http.decodeURLPart
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private fun JsonElement?.child(name: String) = (this as? JsonObject)?.get(name) as? JsonObject
private fun JsonElement?.singlePage() = (child("query")?.get("pages") as? JsonArray)?.singleOrNull() as? JsonObject

private val thumbnail = Regex(
    "https://(?:thumb|upload)[.]wikimedia[.]org/wikipedia/commons/thumb/[0-9a-f]/[0-9a-f]{2}/" +
        "([^/?#]+)/330px-([^/?#]+[.](?:jpg|jpeg|png))", RegexOption.IGNORE_CASE,
)

private fun JsonObject.publicThumbnail(file: String): String? {
    if (field("ns") != "6" || field("imagerepository") != "local" ||
        field("title").replace(' ', '_') != "File:$file") return null
    val info = (get("imageinfo") as? JsonArray)?.singleOrNull() as? JsonObject ?: return null
    val rights = info.child("extmetadata") ?: return null
    fun value(key: String) = (rights.child(key)?.get("value") as? JsonPrimitive)?.content?.lowercase()
    if (value("License") !in setOf("pd", "cc-zero", "cc0") ||
        value("AttributionRequired") != "false" || value("Copyrighted") != "false" ||
        value("Restrictions") != "") return null

    // Commons may append tracking parameters. Only request the exact thumbnail of the checked file.
    val address = info.field("thumburl").substringBefore('?')
    val match = thumbnail.matchEntire(address) ?: return null
    if (match.groupValues[1].decodeURLPart() != file ||
        match.groupValues[2].decodeURLPart() !in listOf(file, "$file.png")) return null
    return checkedCoverUrl(ArtworkSource.URL, address)
}

/** Never infer a work from a title or use a local fair-use upload from Wikipedia. */
internal suspend fun loadWikiPreview(http: ProviderTransport, itemId: String): Artwork? {
    if (!itemId.matches(Regex("Q[1-9][0-9]{0,17}"))) return null
    val entity = wikiSearch(http, mapOf(
        "action" to "wbgetentities", "format" to "json", "ids" to itemId,
        "props" to "sitelinks", "sitefilter" to "enwiki",
    )).child("entities").child(itemId) ?: return null
    if (entity.field("type") != "item" || entity.field("id") != itemId) return null
    val link = entity.child("sitelinks").child("enwiki") ?: return null
    val title = link.field("title")
    if (link.field("site") != "enwiki" || title.isBlank() || title.length > 255 ||
        title.any { it.isISOControl() || it == '|' }) return null

    val query = mapOf("action" to "query", "format" to "json", "formatversion" to "2")
    val article = wikiGate.get(http, "https://en.wikipedia.org/w/api.php", query + mapOf(
        "titles" to title, "prop" to "pageprops|pageimages", "ppprop" to "wikibase_item",
        "piprop" to "name", "pilicense" to "free",
    )).singlePage() ?: return null
    if (article.field("ns") != "0" || article.child("pageprops")?.field("wikibase_item") != itemId) return null
    val file = article.field("pageimage")
    if (file.isBlank() || file == "." || file == ".." || file.length > 255 || file.any { it.isISOControl() || it in "|/\\?#" }) return null

    val address = wikiGate.get(http, "https://commons.wikimedia.org/w/api.php", query + mapOf(
        "titles" to "File:$file", "prop" to "imageinfo", "iiprop" to "url|extmetadata", "iiurlwidth" to "330",
        "iiextmetadatafilter" to "License|AttributionRequired|Copyrighted|Restrictions",
    )).singlePage()?.publicThumbnail(file) ?: return null
    val image = http.cover(address)
    return inspectArtwork(image.bytes, ArtworkSource.URL, address).takeIf { it.width <= 330 }
        ?.copy(linkedId = itemId, expiresAtMillis = image.expiresAt)
}
