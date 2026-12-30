package app.momently.data.providers

import app.momently.media.GameStore
import app.momently.media.StoreBatch
import app.momently.media.StoreGame
import kotlinx.serialization.json.*

/** Only the authenticated helper produces this envelope. Manifest imports use a separate mapper. */
internal fun parseEpicAccount(text: String): StoreBatch {
    require(text.length in 1..16 * 1024 * 1024)
    val response = Json.parseToJsonElement(text).jsonObject
    val account = response.field("accountId").lowercase()
    require(account.matches(Regex("[0-9a-f]{32}")))
    val games = response.getValue("games").jsonArray
    val playtime = response.getValue("playtime").jsonArray
    require(games.size <= 100_000 && playtime.size <= 100_000)

    // A missing counter is unknown. Never sum multiple snapshots or infer a zero.
    val counters = mutableMapOf<String, Long>()
    for (entry in playtime) {
        val row = entry as? JsonObject ?: continue
        val id = row.field("artifactId")
        val seconds = row.field("totalTime").toLongOrNull() ?: continue
        if (id.isBlank() || seconds < 0 || seconds / 60 > UInt.MAX_VALUE.toLong()) continue
        counters[id] = maxOf(counters[id] ?: 0, seconds / 60)
    }

    val items = games.mapNotNull { entry ->
        val row = entry as? JsonObject ?: return@mapNotNull null
        val artifact = row.field("artifactId").takeIf(String::isNotBlank) ?: return@mapNotNull null
        val product = row.field("namespace") + ":" + row.field("catalogItemId")
        try {
            StoreGame(GameStore.EPIC, account, product, row.field("title").trim(), counters[artifact])
        } catch (_: IllegalArgumentException) {
            null
        }
    }
    return StoreBatch(items, games.size - items.size)
}
