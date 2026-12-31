package app.momently.data.vault

import kotlinx.serialization.json.*

// A deletion is reversible. Keep the other side's edits even if the user chooses trash,
// and require a choice before hiding a work that was edited while the device was offline.
internal class JournalTrash(local: JsonObject, remote: JsonObject, base: JsonObject?) {
    private val localEdits by lazy { changed(local, base) }
    private val remoteEdits by lazy { changed(remote, base) }

    fun conflicts(table: String, id: List<String>, field: String, left: JsonObject?, right: JsonObject?,
                  prior: JsonObject?): Boolean {
        if (table == "trash" && prior == null) {
            return left == null && id in localEdits || right == null && id in remoteEdits
        }
        if (field != "trashedAt" || prior?.get("trashedAt")?.jsonPrimitive?.contentOrNull != null) return false
        if (table == "albumProfiles") {
            val album = listOf("ALBUM", id.first())
            return left?.get(field)?.jsonPrimitive?.contentOrNull == null && album in localEdits ||
                right?.get(field)?.jsonPrimitive?.contentOrNull == null && album in remoteEdits
        }
        if (prior == null) return false
        return left?.get(field)?.jsonPrimitive?.contentOrNull == null && left != prior ||
            right?.get(field)?.jsonPrimitive?.contentOrNull == null && right != prior
    }

    private fun changed(current: JsonObject, base: JsonObject?): Set<List<String>> {
        val before = base?.ownedRows().orEmpty()
        return current.ownedRows().filter { (key, rows) -> rows != before[key] }.keys
    }

    // Group by typed owner. Ordering within a table depends on each device's insertion order.
    private fun JsonObject.ownedRows(): Map<List<String>, Set<Pair<String, JsonObject>>> {
        val output = mutableMapOf<List<String>, MutableSet<Pair<String, JsonObject>>>()
        fun JsonObject.id(column: String) = getValue(column).jsonPrimitive.content
        fun rows(table: String) = get(table)?.jsonArray.orEmpty().map { it.jsonObject }
        val seasons = rows("seasons").associate { it.id("id") to it.id("seriesId") }
        val episodes = rows("episodes").associate { it.id("id") to seasons.getValue(it.id("seasonId")) }
        for ((table, values) in this) {
            if (values !is JsonArray) continue
            for (value in values) {
                val row = value.jsonObject
                fun own(kind: String, id: String) {
                    output.getOrPut(listOf(kind, id)) { mutableSetOf() }.add(table to row)
                }
                when (table) {
                    "movies" -> own("MOVIE", row.id("id"))
                    "movieDetails", "movieWatches", "movieEditions" -> own("MOVIE", row.id("movieId"))
                    "games" -> own("GAME", row.id("id"))
                    "sessions", "steamApps" -> own("GAME", row.id("gameId"))
                    "relations" -> {
                        own("GAME", row.id("sourceId"))
                        own("GAME", row.id("targetId"))
                    }
                    "series" -> own("SERIES", row.id("id"))
                    "seasons", "episodeMappings" -> own("SERIES", row.id("seriesId"))
                    "seasonDetails", "episodes" -> own("SERIES", seasons.getValue(row.id("seasonId")))
                    "episodeDetails", "episodeSources", "episodeWatches" ->
                        own("SERIES", episodes.getValue(row.id("episodeId")))
                    "albums" -> own("ALBUM", row.id("id"))
                    "albumProfiles", "albumListens" -> own("ALBUM", row.id("albumId"))
                    "songs" -> own("MUSIC", row.id("id"))
                    "musicDetails", "listens", "credits", "tracks", "releases" -> own("MUSIC", row.id("songId"))
                    "tags", "workIdentities" -> own(row.id("kind"), row.id("mediaId"))
                }
            }
        }
        return output
    }
}
