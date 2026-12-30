package app.momently.data.providers

import app.momently.media.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.*
import kotlin.time.Instant

private val validId = Regex("[1-9][0-9]{0,17}")
private val validSlug = Regex("[a-zA-Z0-9_-]{1,180}")

private fun JsonObject.child(key: String) = get(key) as? JsonObject
private fun JsonObject.objects(key: String) = (get(key) as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
private fun JsonObject.text(key: String) = field(key).plain().filterNot(Char::isISOControl).take(180)
private fun JsonObject.names(key: String, name: String = "name") =
    objects(key).map { it.text(name) }.nonempty()
private fun List<String>.nonempty() = filter(String::isNotBlank).distinct().take(24)
private fun String.date() = runCatching { LocalDate.parse(this) }.getOrNull()?.takeIf { it.year in 1..9999 }
private fun List<String>.label() = take(8).joinToString(" / ")

private fun JsonObject.overview(key: String) =
    field(key).replace(Regex("\\s+"), " ").filterNot(Char::isISOControl).trim().take(4096)

private fun JsonObject.score(key: String, maximum: Int): Int? {
    val score = field(key).toDoubleOrNull() ?: return null
    if (score !in 0.0..maximum.toDouble() || field(key + "_count").toLongOrNull() == 0L) return null
    if (score == 0.0 && field(key + "_count").toLongOrNull() == null) return null
    return (score * 100 / maximum + 0.5).toInt()
}

internal fun rawgGame(row: JsonObject): CatalogGame? {
    val id = row.field("id").takeIf(validId::matches) ?: return null
    val slug = row.field("slug").takeIf(validSlug::matches).orEmpty()
    val name = row.text("name").ifEmpty { return null }
    return CatalogGame(
        CatalogIdentity(GameCatalog.RAWG, id, slug), name, row.text("name_original"),
        row.objects("platforms").mapNotNull { it.child("platform")?.text("name") }.nonempty(),
        row.field("released").date(), row.names("developers").label(), row.names("publishers").label(),
        row.names("genres").label(), overview = row.overview("description_raw"),
        scoreTenths = row.score("rating", 5),
    )
}

internal fun igdbGame(row: JsonObject): CatalogGame? {
    val id = row.field("id").takeIf(validId::matches) ?: return null
    val slug = row.field("slug").takeIf(validSlug::matches) ?: return null
    val name = row.text("name").ifEmpty { return null }
    fun companies(role: String) = row.objects("involved_companies")
        .filter { it.field(role) == "true" }.mapNotNull { it.child("company")?.text("name") }.nonempty().label()
    val date = row.field("first_release_date").toLongOrNull()?.takeIf { it in 1..253402300799L }
        ?.let { Instant.fromEpochSeconds(it).toLocalDateTime(TimeZone.UTC).date }
    return CatalogGame(
        CatalogIdentity(GameCatalog.IGDB, id, slug), name, platforms = row.names("platforms"), released = date,
        developer = companies("developer"), publisher = companies("publisher"),
        genre = row.names("genres").label(), edition = row.text("version_title"),
        overview = row.overview("summary"), scoreTenths = row.score("rating", 100),
    )
}

/** Import a user-provided, licensed MobyGames game object or games response. */
internal fun mobyGames(input: String): List<CatalogGame> {
    require(input.length in 2..500_000)
    return mobyResponse(Json.parseToJsonElement(input))
}

internal fun mobyResponse(payload: JsonElement): List<CatalogGame> {
    val rows = when {
        payload is JsonArray -> payload
        payload is JsonObject && "games" in payload -> payload.getValue("games").jsonArray
        else -> listOf(payload)
    }
    return rows.filterIsInstance<JsonObject>().mapNotNull { row ->
        val id = row.field("game_id").takeIf(validId::matches) ?: return@mapNotNull null
        val name = row.text("title").ifEmpty { return@mapNotNull null }
        val platforms = row.objects("platforms")
        val date = row.field("release_date").date() ?: platforms.singleOrNull()?.let {
            it.field("release_date").date() ?: it.field("first_release_date").date()
        }
        fun companies(role: String) = (row[role] as? JsonArray).orEmpty().mapNotNull {
            when (it) {
                is JsonObject -> it.text("name").ifBlank { it.text("company_name") }
                is JsonPrimitive -> it.contentOrNull?.plain()?.take(180)
                else -> null
            }
        }.nonempty().label()
        CatalogGame(
            CatalogIdentity(GameCatalog.MOBY, id), name,
            platforms = row.names("platforms").ifEmpty { row.names("platforms", "platform_name") }, released = date,
            developer = companies("developers"), publisher = companies("publishers"),
            genre = row.names("genres").ifEmpty { row.names("genres", "genre_name") }.label(),
        )
    }.distinctBy { it.identity.id }.take(100)
}

internal fun gridGames(result: JsonObject): List<CatalogGame> {
    check(result.field("success") == "true")
    val data = result.getValue("data")
    val games = if (data is JsonObject) listOf(data) else data.jsonArray.filterIsInstance<JsonObject>()
    return games.mapNotNull { row ->
        val id = row.field("id").takeIf(validId::matches) ?: return@mapNotNull null
        val name = row.text("name").ifEmpty { return@mapNotNull null }
        CatalogGame(CatalogIdentity(GameCatalog.GRID, id), name)
    }
}

internal fun gridImages(game: CatalogIdentity, role: GridRole, result: JsonObject): List<GridImage> {
    check(result.field("success") == "true")
    val path = role.assetPath
    val allowed = Regex("https://cdn[0-9]*[.]steamgriddb[.]com/$path/[A-Za-z0-9_-]{1,128}[.](?:jpg|jpeg|png|webp|ico)")
    return result.results("data").mapNotNull { row ->
        if (listOf("nsfw", "epilepsy", "humor").any { row.field(it) in listOf("true", "1") }) return@mapNotNull null
        val id = row.field("id").takeIf(validId::matches) ?: return@mapNotNull null
        val url = row.field("url").takeIf(allowed::matches) ?: return@mapNotNull null
        fun size(key: String) = row.field(key).toIntOrNull()?.takeIf { it in 1..16384 }
        GridImage(game, id, role, row.child("author")?.text("name").orEmpty(), size("width"), size("height"), url)
    }.distinctBy { it.id }.take(20).toList()
}
