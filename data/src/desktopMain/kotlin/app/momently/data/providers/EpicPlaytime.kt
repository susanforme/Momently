package app.momently.data.providers

import app.momently.data.servers.StoreSession
import app.momently.media.GameStore
import app.momently.media.StoreBatch
import app.momently.media.StoreGame
import io.ktor.client.HttpClient
import io.ktor.client.request.*
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

private const val LIBRARY = "https://library-service.live.use1a.on.epicgames.com/library/api/public"
private const val CATALOG = "https://catalog-public-service-prod06.ol.epicgames.com/catalog/api/shared/namespace"
private val catalogId = Regex("[A-Za-z0-9_.-]{1,160}")
private fun String.validId() = this != "." && this != ".." && matches(catalogId)

internal suspend fun readEpicLibrary(client: HttpClient, session: StoreSession): StoreBatch {
    val account = session.account
    require(account.matches(Regex("[a-f0-9]{32}")))
    require(session.access.length in 1..16_384 && session.access.all { it.code in 33..126 })
    suspend fun get(url: String, configure: HttpRequestBuilder.() -> Unit = {}) = client.prepareGet(url) {
        bearerAuth(session.access)
        header(HttpHeaders.CacheControl, "no-store")
        configure()
    }.execute { it.epicJson() }

    val totals = get("$LIBRARY/playtime/account/$account/all").jsonArray
    val records = mutableListOf<JsonObject>()
    val seen = mutableSetOf<String>()
    var cursor = ""
    do {
        val page = get("$LIBRARY/items") {
            parameter("includeMetadata", "true")
            if (cursor.isNotEmpty()) parameter("cursor", cursor)
        }.jsonObject
        val rows = page.getValue("records").jsonArray
        require(records.size + rows.size <= 100_000)
        rows.mapTo(records) { it.jsonObject }
        cursor = page.getValue("responseMetadata").jsonObject.field("nextCursor")
        if (cursor.isNotEmpty()) require(cursor.length <= 2048 && seen.size < 1000 && seen.add(cursor))
    } while (cursor.isNotEmpty())

    return epicGames(account, records, totals) { namespace, id ->
        val info = get("$CATALOG/$namespace/bulk/items") {
            parameter("id", id)
            parameter("includeMainGameDetails", "true")
        }.jsonObject
        info[id] as? JsonObject
    }
}

internal suspend fun epicGames(
    account: String, games: List<JsonObject>, playtime: JsonArray,
    catalog: suspend (String, String) -> JsonObject?,
): StoreBatch {
    require(account.matches(Regex("[a-f0-9]{32}")))
    require(games.size <= 100_000 && playtime.size <= 100_000)
    val counters = mutableMapOf<String, Long>()
    for (entry in playtime) {
        val row = entry as? JsonObject ?: continue
        val id = row.field("artifactId")
        val seconds = (row["totalTime"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull ?: continue
        if (id.isBlank() || !seconds.isFinite() || seconds < 0 || seconds / 60 >= UInt.MAX_VALUE.toLong() + 1) continue
        // Multiple snapshots of the same artifact are not separate play sessions.
        counters[id] = maxOf(counters[id] ?: 0, seconds.toLong() / 60)
    }

    suspend fun game(row: JsonObject): StoreGame? {
        val namespace = row.field("namespace")
        val id = row.field("catalogItemId")
        val artifact = row.field("appName")
        if (!namespace.validId() || !id.validId() || artifact.isBlank() || artifact == "1" ||
            namespace == "ue" || row.field("sandboxType") == "PRIVATE") return null
        val metadata = (row["metadata"] as? JsonObject)?.takeIf {
            it.field("title").isNotBlank() && it["categories"] is JsonArray
        } ?: catalog(namespace, id) ?: return null
        if (metadata["mainGameItem"] is JsonObject) return null
        val categories = metadata["categories"] as? JsonArray
        if (categories?.any { (it as? JsonObject)?.field("path") == "mods" } == true) return null
        val title = metadata.field("title").trim()
        if (title.length !in 1..1024 || title.any(Char::isISOControl)) return null
        return StoreGame(GameStore.EPIC, account, "$namespace:$id", title, counters[artifact], metadata.epicArtwork())
    }

    val items = mutableListOf<StoreGame>()
    for (chunk in games.chunked(4)) {
        currentCoroutineContext().ensureActive()
        coroutineScope { chunk.map { async { game(it) } }.awaitAll().filterNotNullTo(items) }
    }
    return StoreBatch(items, games.size - items.size)
}
