package app.momently.data.providers

import app.momently.media.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import kotlin.time.TimeSource

internal fun chineseSteamCover(appId: String): String? =
    steamCover(appId)?.removeSuffix(".jpg")?.plus("_schinese.jpg")

internal fun isSteamCover(appId: String, address: String): Boolean =
    address == steamCover(appId) || address == chineseSteamCover(appId)

interface SteamPosterSource {
    suspend fun chinesePoster(appId: String): String?
}

/** Use Steam's language-specific library capsule. Storefront banners can have a different locale. */
internal class SteamPosters(private val http: MetadataHttp) {
    private val gate = RequestGate(250)
    private val lock = Mutex()
    private val checked = linkedMapOf<String, Pair<TimeSource.Monotonic.ValueTimeMark, String?>>()

    suspend fun chinese(appId: String): String? = lock.withLock {
        val localized = chineseSteamCover(appId) ?: return@withLock null
        checked[appId]?.let { (at, url) -> if (at.elapsedNow().inWholeHours < 12) return@withLock url }
        val input = buildJsonObject {
            putJsonArray("ids") { addJsonObject { put("appid", appId.toLong()) } }
            putJsonObject("context") { put("language", "schinese"); put("country_code", "CN") }
            putJsonObject("data_request") { put("include_assets", true) }
        }
        val response = gate.get(http, "https://api.steampowered.com/IStoreBrowseService/GetItems/v1/",
            mapOf("input_json" to input.toString()))
        val app = response.jsonObject.getValue("response").jsonObject.getValue("store_items").jsonArray
            .map { it.jsonObject }.singleOrNull { it.field("appid") == appId && it.field("success") == "1" }
            ?: return@withLock null
        val file = app.getValue("assets").jsonObject.field("library_capsule")
        // Never copy an arbitrary path or host from a store response.
        val url = localized.takeIf { file == it.substringAfterLast('/') }
        if (checked.size >= 2048) checked.remove(checked.keys.first())
        checked[appId] = TimeSource.Monotonic.markNow() to url
        url
    }
}

suspend fun MetadataService.steamPreview(appId: String, language: String): Artwork {
    val standard = requireNotNull(steamCover(appId))
    if (steamLanguage(language) == "schinese" && this is SteamPosterSource) {
        try {
            val url = chinesePoster(appId)
            if (url != null && url == chineseSteamCover(appId)) return download(ArtworkSource.STEAM, url)
        } catch (e: CancellationException) { throw e }
        catch (_: ProviderBusyException) { throw ProviderBusyException() }
        catch (_: Exception) { /* A missing localized file need not hide the standard poster. */ }
    }
    return download(ArtworkSource.STEAM, standard)
}
