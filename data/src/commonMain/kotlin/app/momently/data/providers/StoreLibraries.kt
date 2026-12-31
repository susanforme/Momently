package app.momently.data.providers

import app.momently.data.servers.TokenVault
import app.momently.media.*
import io.ktor.client.HttpClient
import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.*
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.io.readByteArray
import kotlinx.serialization.json.*

fun steamCover(appId: String): String? {
    if (appId.toUIntOrNull()?.takeIf { it > 0u }?.toString() != appId) return null
    return "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/$appId/library_600x900.jpg"
}

private val steamId = Regex("[0-9]{17}")
private val iconHash = Regex("[a-fA-F0-9]{40}")
private val steamGate = RequestGate(500)
private const val MAX_BODY = 16 * 1024 * 1024

// Public storefront search has no account context. A package or bundle ID is not an AppID.
internal suspend fun searchSteamStore(http: MetadataHttp, query: String, language: String): List<MetadataCandidate> {
    val term = query.trim()
    if (term.isEmpty()) return emptyList()
    require(term.length <= 256 && term.none(Char::isISOControl))
    val chinese = language.substringBefore('-').equals("zh", ignoreCase = true)
    // Without a storefront country Steam can return an empty result even for known games.
    val response = steamGate.get(http, "https://store.steampowered.com/api/storesearch/", mapOf(
        "term" to term, "l" to if (chinese) "schinese" else "english", "cc" to if (chinese) "CN" else "US",
    ))
    return response.results("items").mapNotNull { row ->
        if (row.field("type") != "app") return@mapNotNull null
        val id = row.field("id")
        val page = GamePage.Steam.resolve(id)?.takeIf { it.externalId == id } ?: return@mapNotNull null
        val title = (row["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
            ?: return@mapNotNull null
        if (title.length !in 1..256 || title.any(Char::isISOControl)) return@mapNotNull null
        page.copy(title = title)
    }.distinctBy { it.externalId }.take(12).toList()
}

// CPlayer_GetOwnedGames_Request field 7 takes a Steam API language name, not a BCP 47 tag.
internal fun steamLanguage(language: String) =
    if (language.substringBefore('-').equals("zh", ignoreCase = true)) "schinese" else "english"

internal class SteamLibrary(private val client: HttpClient, private val vault: TokenVault?) {
    private suspend fun call(path: String, secret: String, arguments: Map<String, String>): JsonObject =
        steamGate.read {
            client.prepareGet("https://api.steampowered.com/$path") {
                header("x-webapi-key", secret)
                arguments.forEach { (name, value) -> parameter(name, value) }
                parameter("format", "json")
            }.execute { response ->
                when (response.status.value) {
                    401, 403 -> throw ProviderAccessException()
                    429, 503 -> throw ProviderBusyException()
                    else -> check(response.status == HttpStatusCode.OK)
                }
                check(response.contentType()?.withoutParameters() == ContentType.Application.Json)
                response.contentLength()?.let { require(it in 1L..MAX_BODY.toLong()) }
                val bytes = response.bodyAsChannel().readRemaining(MAX_BODY + 1L).readByteArray()
                require(bytes.size in 1..MAX_BODY)
                bytes.decodeToString(throwOnInvalidSequence = true)
            }
        }.jsonObject

    suspend fun load(account: String, key: String, remember: Boolean, language: String = "en"): StoreBatch {
        // A pasted address supplies identity only. Never send a secret to a user-supplied URL.
        val supplied = account.removeSuffix("/")
        val profile = supplied.removePrefix("https://steamcommunity.com/profiles/")
        val secret = key.ifBlank {
            vault?.steamLogin()?.takeIf { it.first == profile }?.second ?: throw ProviderAccessException()
        }
        if (!secret.matches(Regex("[0-9A-Fa-f]{32}"))) throw ProviderAccessException()
        val id = if (steamId.matches(profile)) profile else {
            val vanity = Regex("https://steamcommunity[.]com/id/([A-Za-z0-9_-]{2,64})")
                .matchEntire(supplied)?.groupValues?.get(1) ?: throw ProviderAccessException()
            val response = call("ISteamUser/ResolveVanityURL/v1/", secret, mapOf("vanityurl" to vanity))
                .get("response") as? JsonObject ?: throw ProviderAccessException()
            response.field("steamid").takeIf { response.field("success") == "1" && steamId.matches(it) }
                ?: throw ProviderAccessException()
        }
        val payload = call("IPlayerService/GetOwnedGames/v1/", secret, mapOf(
            "steamid" to id, "include_appinfo" to "true", "include_played_free_games" to "true",
            "language" to steamLanguage(language),
        ))
        val result = ownedGames(id, payload)
        if (remember && key.isNotBlank()) {
            try {
                checkNotNull(vault).saveSteamLogin(id, secret)
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { throw StoreCredentialException() }
        }
        return result
    }
}

private fun JsonArray.batch(transform: (JsonObject) -> StoreGame): StoreBatch {
    require(size <= 100_000)
    val games = mapNotNull { row ->
        try { (row as? JsonObject)?.let(transform) }
        catch (_: IllegalArgumentException) { null }
    }
    return StoreBatch(games, size - games.size)
}

private fun ownedGames(account: String, root: JsonObject): StoreBatch {
    require(steamId.matches(account))
    val body = root["response"] as? JsonObject ?: throw StoreHiddenException()
    val rows = body["games"] as? JsonArray
        ?: if (body.field("game_count") == "0") return StoreBatch(emptyList()) else throw StoreHiddenException()
    return rows.batch {
        val id = it.field("appid")
        val time = it.field("playtime_forever")
        val hash = it.field("img_icon_url")
        StoreGame(GameStore.STEAM, account, id, it.field("name").trim().ifBlank { "Steam · $id" },
            if (time.isEmpty()) null else time.toLong(),
            if (iconHash.matches(hash)) "https://media.steampowered.com/steamcommunity/public/images/apps/$id/$hash.jpg" else null)
    }
}

private val epicImageTypes = listOf(
    "DieselStoreFrontTall", "OfferImageTall", "Thumbnail", "DieselGameBox", "OfferImageWide", "DieselStoreFrontWide",
)

/** Prefer the store's portrait art, even when a landscape image precedes it. */
internal fun JsonObject.epicArtwork(): String? = (this["keyImages"] as? JsonArray).orEmpty()
    .asSequence().filterIsInstance<JsonObject>().mapNotNull { image ->
        val priority = epicImageTypes.indexOf(image.field("type"))
        val url = image.field("url")
        if (priority >= 0 && isEpicArtwork(url)) priority to url else null
    }.minByOrNull { it.first }?.second

private fun epicGame(account: String, row: JsonObject): StoreGame {
    val metadata = row["metadata"] as? JsonObject
    val namespace = row.field("CatalogNamespace").ifBlank { metadata?.field("namespace").orEmpty() }
    val item = row.field("CatalogItemId").ifBlank { metadata?.field("id").orEmpty() }
    val app = row.field("AppName").ifBlank { row.field("app_name") }
    require(app.isNotBlank() && row.field("bIsIncompleteInstall") != "true")
    val title = row.field("DisplayName").ifBlank { row.field("app_title") }.ifBlank { app }
    return StoreGame(GameStore.EPIC, account, "$namespace:$item", title.trim(),
        iconUrl = metadata?.epicArtwork() ?: row.epicArtwork())
}

internal fun parseStoreFile(store: GameStore, account: String, text: String): StoreBatch {
    require(text.length in 1..MAX_BODY)
    val source = text.removePrefix("\uFEFF").trim()
    val profile = account.removeSuffix("/").removePrefix("https://steamcommunity.com/profiles/")
    val label = if (store == GameStore.STEAM) profile.takeIf(steamId::matches) ?: "local"
        else account.ifBlank { "local" }
    if (store == GameStore.STEAM && source.startsWith("\"AppState\"")) {
        fun field(name: String) = Regex("""(?im)^\s*"$name"\s*"([^"\r\n]+)"\s*$""")
            .find(source)?.groupValues?.get(1).orEmpty()
        val id = field("appid")
        return StoreBatch(listOf(StoreGame(store, label, id, field("name").ifBlank { "Steam · $id" })))
    }
    val root = Json.parseToJsonElement(source)
    if (store == GameStore.STEAM) {
        if (!steamId.matches(profile)) throw ProviderAccessException()
        return ownedGames(profile, root.jsonObject)
    }
    return when (root) {
        is JsonArray -> root.batch { epicGame(label, it) }
        is JsonObject -> StoreBatch(listOf(epicGame(label, root)))
        else -> throw IllegalArgumentException()
    }
}
