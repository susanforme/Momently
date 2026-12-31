package app.momently.data.providers

import app.momently.media.*
import app.momently.data.SteamIcons
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpRedirect
import io.ktor.client.plugins.pluginOrNull
import io.ktor.client.request.*
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.*
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.io.readByteArray
import kotlinx.serialization.json.*

private const val STATS_API = "https://api.steampowered.com/ISteamUserStats/"
private const val MAX_STATS_BYTES = 16 * 1024 * 1024
private const val MAX_ICON_BYTES = 512 * 1024
private const val MAX_ACHIEVEMENTS = 5_000
private val achievementRequests = RequestGate(500)
private val accountNumber = Regex("[1-9][0-9]{16}")
private val userKey = Regex("[0-9a-fA-F]{32}")

// Both the legacy schema URLs and the current Steam Community CDN pin icons to the AppID.
private val achievementIcon = Regex(
    """https://(?:media\.steampowered\.com|steamcdn-a\.akamaihd\.net|(?:cdn|shared|community)(?:\.(?:akamai|fastly|cloudflare))?\.steamstatic\.com)/""" +
        """(?:steamcommunity/public|community_assets)/images/apps/([1-9][0-9]{0,9})/[a-zA-Z0-9_-]{1,256}\.(?:jpg|jpeg|png)""",
)

internal fun validSteamAchievementIcon(url: String, appId: String): Boolean =
    url.length <= 512 && appId.toUIntOrNull()?.toString() == appId &&
        achievementIcon.matchEntire(url)?.groupValues?.get(1) == appId

// Never let a transport/JSON exception propagate a credential, response fragment or profile URL.
private suspend fun <T> HttpClient.readAchievements(block: suspend () -> T): T = try {
    check(pluginOrNull(HttpRedirect) == null)
    currentCoroutineContext().ensureActive()
    block()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (busy: ProviderBusyException) {
    throw busy
} catch (access: ProviderAccessException) {
    throw access
} catch (hidden: StoreHiddenException) {
    throw hidden
} catch (_: Exception) {
    throw StoreSignInUnavailableException()
}

private suspend fun HttpResponse.limitedBytes(limit: Int): ByteArray {
    contentLength()?.let { require(it in 1L..limit.toLong()) }
    val bytes = bodyAsChannel().readRemaining(limit + 1L).readByteArray()
    require(bytes.size in 1..limit)
    return bytes
}

internal suspend fun fetchSteamAchievementIcon(client: HttpClient, appId: String, url: String): ByteArray =
    client.readAchievements {
        require(validSteamAchievementIcon(url, appId))
        client.prepareGet(url) {
            header(HttpHeaders.Accept, "image/jpeg, image/png")
            header(HttpHeaders.CacheControl, "no-store")
        }.execute { response ->
            if (response.status.value in listOf(429, 503)) throw ProviderBusyException()
            check(response.status == HttpStatusCode.OK)
            val type = response.contentType()?.withoutParameters()
            check(type == ContentType.Image.JPEG || type == ContentType.Image.PNG)
            val bytes = response.limitedBytes(MAX_ICON_BYTES)
            val image = inspectArtwork(bytes)
            check(image.width <= 1024 && image.height <= 1024)
            check((type == ContentType.Image.PNG) == (bytes[0] == 0x89.toByte()))
            bytes
        }
    }

private fun JsonObject.checkPrivacy() {
    val message = field("error").lowercase()
    if ("not public" in message || "private" in message || "not visible" in message) throw StoreHiddenException()
}

private suspend fun HttpClient.stats(
    appId: String, language: String, key: String, accountId: String? = null,
): JsonObject {
    val endpoint = if (accountId == null) "GetSchemaForGame/v2/" else "GetPlayerAchievements/v1/"
    return achievementRequests.read {
        prepareGet(STATS_API + endpoint) {
            header(HttpHeaders.UserAgent, "Momently/0.1")
            header(HttpHeaders.CacheControl, "no-store")
            header("x-webapi-key", key)
            parameter("appid", appId)
            parameter("l", steamLanguage(language))
            parameter("format", "json")
            if (accountId != null) parameter("steamid", accountId)
        }.execute { response ->
            val status = response.status.value
            val result = response.headers["X-EResult"]
            if (status == 429 || status == 503 || result == "25" || result == "84") throw ProviderBusyException()
            val json = response.contentType()?.withoutParameters() == ContentType.Application.Json
            if (status == 400 || status == 401 || status == 403 || result == "15") {
                // Steam also returns the profile privacy error in a JSON body on HTTP 403.
                if (accountId != null && json && response.contentLength() != 0L) {
                    val text = response.limitedBytes(64 * 1024).decodeToString()
                    val error = runCatching { Json.parseToJsonElement(text).jsonObject["playerstats"] as? JsonObject }.getOrNull()
                    error?.checkPrivacy()
                }
                if (status != 400) throw ProviderAccessException()
            }
            check(status == 200 && (result == null || result == "1") && json)
            response.limitedBytes(MAX_STATS_BYTES).decodeToString(throwOnInvalidSequence = true)
                .also { check(!it.contains(key, ignoreCase = true)) }
        }
    }.jsonObject
}

private fun JsonObject.achievementCode(field: String): String {
    val value = get(field) as? JsonPrimitive
    require(value != null && value.isString)
    return value.content.also { require(it.isNotBlank() && it.length <= 256 && it.none(Char::isISOControl)) }
}

private fun JsonObject.checkApp(appId: String) {
    for (key in listOf("appid", "gameid")) if (key in this) require(field(key) == appId)
}

private fun JsonObject.definitions(appId: String): List<GameAchievement> {
    val game = getValue("game").jsonObject
    game.checkApp(appId)
    val stats = game["availableGameStats"]?.jsonObject
    val rows = stats?.get("achievements")?.jsonArray
    if (rows == null) {
        // A valid game can have statistics only. Empty/truncated objects are not confirmation.
        check(stats?.get("stats") is JsonArray || (game.field("gameName").isNotBlank() && "gameVersion" in game))
        return emptyList()
    }
    require(rows.size <= MAX_ACHIEVEMENTS)
    val codes = mutableSetOf<String>()
    return rows.map { element ->
        val row = element.jsonObject
        val code = row.achievementCode("name")
        require(codes.add(code))
        val hidden = when (row.field("hidden")) {
            "0", "false", "" -> false
            "1", "true" -> true
            else -> error("Invalid hidden flag")
        }
        fun icon(field: String) = row.field(field).takeIf { validSteamAchievementIcon(it, appId) }
        GameAchievement(
            code, row.field("displayName").plain().take(1024).ifBlank { code },
            row.field("description").plain(), hidden, icon("icon"), icon("icongray"), false, null,
        )
    }
}

private class Unlock(val achieved: Boolean, val time: Long?)

private fun JsonObject.progress(accountId: String, appId: String): Map<String, Unlock> {
    val player = getValue("playerstats").jsonObject
    player.checkPrivacy()
    check(player["success"] == JsonPrimitive(true) && player.field("steamID") == accountId)
    player.checkApp(appId)
    val rows = player.getValue("achievements").jsonArray
    require(rows.size <= MAX_ACHIEVEMENTS)
    return buildMap {
        for (element in rows) {
            val row = element.jsonObject
            val code = row.achievementCode("apiname")
            val unlocked = when (row.field("achieved")) {
                "0", "false" -> false
                "1", "true" -> true
                else -> error("Invalid achievement flag")
            }
            val time = if (unlocked) row.field("unlocktime").toLongOrNull()?.takeIf { it in 1L..253402300799L } else null
            require(put(code, Unlock(unlocked, time)) == null)
        }
    }
}

/** ISteamUserStats requires a personal Web API key. An IPlayerService QR token is not a substitute. */
internal suspend fun fetchSteamAchievements(
    client: HttpClient, accountId: String, appId: String, language: String, key: String,
    known: List<GameAchievement>, refreshSchema: Boolean,
): List<GameAchievement> = client.readAchievements {
    if (!userKey.matches(key)) throw ProviderAccessException()
    require(accountNumber.matches(accountId) && GamePage.Steam.resolve(appId)?.externalId == appId)
    suspend fun schema() = client.stats(appId, language, key).definitions(appId)
    val reuse = known.isNotEmpty() && !refreshSchema
    var definitions = if (reuse) known else schema()
    if (definitions.isEmpty()) return@readAchievements emptyList()
    val states = client.stats(appId, language, key, accountId).progress(accountId, appId)
    if (reuse && (states.size != known.size || known.any { it.code !in states })) definitions = schema()
    // An incomplete response must not manufacture locked entries or silently drop new unlocks.
    check(definitions.size == states.size)
    definitions.map {
        val state = states.getValue(it.code)
        it.copy(unlocked = state.achieved, unlockedAt = state.time)
    }
}

/** Both binary Steam schemas and public definitions use filenames, occasionally without an extension. */
internal fun steamIconUrl(appId: String, raw: String?): String? {
    val name = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (validSteamAchievementIcon(name, appId)) return name
    if ('/' in name) return null
    val file = if ('.' in name) name else "$name.jpg"
    return "https://shared.steamstatic.com/community_assets/images/apps/$appId/$file"
        .takeIf { validSteamAchievementIcon(it, appId) }
}

// This endpoint describes the game, never a player's unlocks. Send no account, key or session.
internal suspend fun fetchPublicSteamIcons(client: HttpClient, appId: String): Map<String, SteamIcons> =
    client.readAchievements {
        require(appId.toUIntOrNull()?.takeIf { it > 0u }?.toString() == appId)
        val response = achievementRequests.read {
            client.prepareGet("https://api.steampowered.com/IPlayerService/GetGameAchievements/v1/") {
                parameter("appid", appId)
                parameter("language", "english")
                header(HttpHeaders.Accept, "application/json")
            }.execute { result ->
                if (result.status.value in listOf(429, 503)) throw ProviderBusyException()
                check(result.status == HttpStatusCode.OK &&
                    result.contentType()?.withoutParameters() == ContentType.Application.Json)
                result.limitedBytes(MAX_STATS_BYTES).decodeToString(throwOnInvalidSequence = true)
            }
        }.jsonObject.getValue("response").jsonObject
        response.checkApp(appId)
        val rows = response.getValue("achievements").jsonArray
        require(rows.size <= MAX_ACHIEVEMENTS)
        buildMap {
            for (element in rows) {
                val row = element.jsonObject
                val code = row.achievementCode("internal_name")
                val icons = SteamIcons(steamIconUrl(appId, row.field("icon")),
                    steamIconUrl(appId, row.field("icon_gray")))
                require(put(code, icons) == null)
            }
        }
    }
