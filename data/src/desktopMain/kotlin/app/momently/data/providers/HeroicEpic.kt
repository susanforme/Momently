package app.momently.data.providers

import app.momently.media.GameStore
import app.momently.media.StoreBatch
import app.momently.media.StoreGame
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

private const val MIB = 1024 * 1024

/** Read only game metadata and local counters under the explicitly chosen Heroic profile. */
suspend fun readHeroicEpic(root: Path, label: String): StoreBatch = withContext(Dispatchers.IO) {
    require(Files.isDirectory(root, NOFOLLOW_LINKS))
    val account = label.trim().ifBlank { "heroic" }
    val metadata = root.directory("legendaryConfig").directory("legendary").directory("metadata")
    val history = root.directory("store").resolve("timestamp.json")
    require(Files.isRegularFile(history, NOFOLLOW_LINKS))
    var remaining = 128 * MIB
    fun read(path: Path, limit: Int): JsonObject {
        val bytes = Files.newInputStream(path, NOFOLLOW_LINKS).use { it.readNBytes(limit + 1) }
        remaining -= bytes.size
        require(bytes.size <= limit)
        return Json.parseToJsonElement(bytes.decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF")).jsonObject
    }

    val times = read(history, 16 * MIB)
    val games = mutableListOf<StoreGame>()
    var skipped = 0
    Files.newDirectoryStream(metadata, "*.json").use { files ->
        for (path in files) {
            ensureActive()
            require(games.size + skipped < 20_000)
            if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) {
                skipped++
                continue
            }
            val game = try {
                val row = read(path, MIB)
                val app = path.fileName.toString().removeSuffix(".json")
                require(app.isNotBlank() && row.field("app_name") == app)
                val info = row.getValue("metadata").jsonObject
                require(info.field("namespace") != "ue" && info["mainGameItem"] !is JsonObject)
                require(info.field("sandboxType") != "PRIVATE")
                require((info["categories"] as? JsonArray).orEmpty().none {
                    (it as? JsonObject)?.field("path") in nonGames
                })
                StoreGame(GameStore.EPIC, account, "${info.field("namespace")}:${info.field("id")}",
                    row.field("app_title").ifBlank { info.field("title") }.trim(), times.minutesFor(app), info.epicArtwork())
            } catch (_: IllegalArgumentException) {
                null
            } catch (_: NoSuchElementException) {
                null
            } catch (_: java.io.IOException) {
                null
            }
            require(remaining >= 0)
            if (game == null) skipped++ else games += game
        }
    }
    StoreBatch(games, skipped)
}

private val nonGames = setOf("assets", "asset-format", "plugins", "projects", "mods", "addons")

private fun Path.directory(name: String) = resolve(name).also { require(Files.isDirectory(it, NOFOLLOW_LINKS)) }

// Electron Store can represent a dotted app name as a path of nested objects.
private fun JsonObject.minutesFor(app: String): Long? {
    val node = this[app] ?: app.split('.').fold<String, JsonElement?>(this) { parent, key ->
        (parent as? JsonObject)?.get(key)
    }
    val total = (node as? JsonObject)?.get("totalPlayed") as? JsonPrimitive ?: return null
    return total.takeUnless { it.isString }?.doubleOrNull
        ?.takeIf { it >= 0 && it < 4294967296.0 }?.toLong()
}
