package app.momently.data.providers

import app.momently.media.EntrySuggestion
import app.momently.media.GamePage
import app.momently.media.ProviderAccessException
import app.momently.media.WikiFacts
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.*

private val detailsGate = RequestGate(500)
private val chineseDate = Regex("([0-9]{4}) *年 *([0-9]{1,2}) *月 *([0-9]{1,2}) *日")
private val englishDate = Regex("([A-Z][a-z]{2}) ([0-9]{1,2}), ([0-9]{4})")
private val months = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

// Only the validated numeric AppID goes to the fixed public endpoint. Never follow a pasted URL.
internal suspend fun loadSteamDetails(http: MetadataHttp, id: String, language: String): EntrySuggestion {
    val page = requireNotNull(GamePage.Steam.resolve(id)?.takeIf { it.externalId == id })

    suspend fun lookup(chinese: Boolean): EntrySuggestion? {
        val response = detailsGate.get(http, "https://store.steampowered.com/api/appdetails/", mapOf(
            "appids" to id, "l" to if (chinese) "schinese" else "english", "cc" to if (chinese) "CN" else "US",
            "filters" to "basic,developers,publishers,platforms,genres,release_date",
        ))
        val result = checkNotNull((response as? JsonObject)?.get(id) as? JsonObject)
        if (result["success"] == JsonPrimitive(false)) return null
        check(result["success"] == JsonPrimitive(true))
        val app = checkNotNull(result["data"] as? JsonObject)
        check(app.field("steam_appid") == id)
        if (app.field("type") !in setOf("game", "dlc", "demo")) throw ProviderAccessException()
        val title = app["name"].label() ?: return null
        val platforms = app["platforms"] as? JsonObject
        val release = app["release_date"] as? JsonObject
        val facts = WikiFacts(
            developers = app.labels("developers"),
            publishers = app.labels("publishers"),
            genres = (app["genres"] as? JsonArray).orEmpty().mapNotNull {
                (it as? JsonObject)?.get("description").label()
            }.distinct().take(12),
            platforms = buildList {
                if (platforms?.get("windows") == JsonPrimitive(true)) add("Windows")
                if (platforms?.get("mac") == JsonPrimitive(true)) add("macOS")
                if (platforms?.get("linux") == JsonPrimitive(true)) add("Linux")
            },
            dates = listOfNotNull(release?.releaseDate()),
        )
        return EntrySuggestion(page.copy(title = title), facts = facts)
    }

    if (language.substringBefore('-').equals("zh", ignoreCase = true)) lookup(true)?.let { return it }
    return lookup(false) ?: throw ProviderAccessException()
}

private fun JsonElement?.label() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
    ?.takeIf { it.length in 1..256 && it.none(Char::isISOControl) }

private fun JsonObject.labels(key: String) =
    (get(key) as? JsonArray).orEmpty().mapNotNull { it.label() }.distinct().take(12)

// Ignore projected, partial and ambiguous storefront dates.
private fun JsonObject.releaseDate(): LocalDate? {
    if (get("coming_soon") != JsonPrimitive(false)) return null
    val date = get("date").label() ?: return null
    val zh = chineseDate.matchEntire(date)?.destructured
    val en = englishDate.matchEntire(date)?.destructured
    return runCatching {
        when {
            zh != null -> {
                val (year, month, day) = zh
                LocalDate(year.toInt(), month.toInt(), day.toInt())
            }
            en != null -> {
                val (month, day, year) = en
                LocalDate(year.toInt(), months.indexOf(month) + 1, day.toInt())
            }
            else -> null
        }
    }.getOrNull()?.takeIf { it.year > 0 }
}
