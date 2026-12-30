package app.momently.data.vault

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** Compare in the remote ID namespace, then write back in this device's ID namespace.
 * Only immutable SQLite natural keys are aliases. Titles and activity IDs never identify duplicates.
 */
internal class JournalIdentities(val local: JsonObject, remote: JsonObject, base: JsonObject?) {
    val normalizedLocal: JsonObject
    val normalizedBase: JsonObject?
    private val localIds: JournalIds

    init {
        val keys = JournalKeys()
        // The first document that names an identity wins. Unpublished local additions stay local.
        remote.remap(keys.index(remote))
        val ids = keys.index(local)
        normalizedLocal = local.remap(ids)
        normalizedBase = base?.let { it.remap(keys.index(it)) }
        localIds = ids.inverse()
    }

    fun forLocal(merged: JsonObject): JsonObject = merged.remap(localIds)
}

private fun JsonObject.text(key: String): String {
    val value = requireNotNull(get(key)).jsonPrimitive
    require(value.isString && value.content.isNotBlank())
    return value.content
}

private fun JsonObject.number(): Long {
    val value = requireNotNull(get("number")).jsonPrimitive
    require(!value.isString)
    return requireNotNull(value.longOrNull)
}

private fun JsonObject.rows(table: String): List<JsonObject> =
    get(table)?.let { rows ->
        require(rows is JsonArray)
        rows.map { it.jsonObject }
    }.orEmpty()

private class NaturalKey<K : Any> {
    private val canonical = mutableMapOf<K, String>()
    private val assigned = mutableMapOf<String, K>()

    fun index(rows: List<JsonObject>, key: (JsonObject) -> K): Map<String, String> {
        val ids = mutableMapOf<String, String>()
        val seen = mutableSetOf<K>()
        for (row in rows) {
            val id = row.text("id")
            val identity = key(row)
            // Two IDs for a key in one snapshot or reuse of an ID for a different identity is unsafe.
            require(seen.add(identity) && assigned.getOrPut(id) { identity } == identity)
            ids[id] = canonical.getOrPut(identity) { id }
        }
        return ids
    }
}

private fun Map<String, String>.resolve(id: String) = requireNotNull(get(id))

private class JournalKeys {
    private val artists = NaturalKey<String>()
    private val albums = NaturalKey<Pair<String, String>>()
    private val seasons = NaturalKey<Pair<String, Long>>()
    private val episodes = NaturalKey<Pair<String, Long>>()
    private val origins = mutableMapOf<String, Pair<String, String>>()
    private val sourceEpisodes = mutableMapOf<Pair<String, String>, String>()
    private val eventOwners = mutableMapOf<String, MutableMap<String, String>>()

    // Reject a moved history row at preview time, before either side can publish it.
    private fun checkOwners(doc: JsonObject, table: String, field: String, aliases: Map<String, String>? = null) {
        val owners = eventOwners.getOrPut(table) { mutableMapOf() }
        val seen = mutableSetOf<String>()
        for (row in doc.rows(table)) {
            val event = row.text("id")
            val id = row.text(field)
            val owner = aliases?.resolve(id) ?: id
            require(seen.add(event) && owners.getOrPut(event) { owner } == owner)
        }
    }

    fun index(doc: JsonObject): JournalIds {
        val artistIds = artists.index(doc.rows("artists")) { it.text("name") }
        val albumIds = albums.index(doc.rows("albums")) {
            artistIds.resolve(it.text("artistId")) to it.text("title")
        }
        val seasonRows = doc.rows("seasons")
        val seasonIds = seasons.index(seasonRows) { it.text("seriesId") to it.number() }
        val episodeRows = doc.rows("episodes")
        val episodeIds = episodes.index(episodeRows) { seasonIds.resolve(it.text("seasonId")) to it.number() }

        // A TVmaze source contradicting either direction of a number match needs manual review.
        val sources = doc.rows("episodeSources")
        if (sources.isNotEmpty()) {
            val shows = seasonRows.associate { it.text("id") to it.text("seriesId") }
            val parents = episodeRows.associate { it.text("id") to shows.resolve(it.text("seasonId")) }
            val seen = mutableSetOf<String>()
            for (source in sources) {
                val id = source.text("episodeId")
                val canonical = episodeIds.resolve(id)
                val origin = source.text("showId") to source.text("externalId")
                require(seen.add(id) && origins.getOrPut(canonical) { origin } == origin)
                require(sourceEpisodes.getOrPut(parents.resolve(id) to origin.second) { canonical } == canonical)
            }
        }
        checkOwners(doc, "movieWatches", "movieId")
        checkOwners(doc, "episodeWatches", "episodeId", episodeIds)
        checkOwners(doc, "sessions", "gameId")
        checkOwners(doc, "listens", "songId")
        return JournalIds(artistIds, albumIds, seasonIds, episodeIds)
    }
}

private class JournalIds(
    val artists: Map<String, String>,
    val albums: Map<String, String>,
    val seasons: Map<String, String>,
    val episodes: Map<String, String>,
    val toLocal: Boolean = false,
) {
    fun inverse(): JournalIds {
        fun Map<String, String>.invert() = entries.associate { it.value to it.key }
        return JournalIds(artists.invert(), albums.invert(), seasons.invert(), episodes.invert(), toLocal = true)
    }
}

private fun JsonObject.remap(ids: JournalIds): JsonObject {
    val result = toMutableMap()
    fun rewrite(table: String, vararg columns: Pair<String, Map<String, String>>) {
        if (table !in this) return
        var changed = false
        val rows = rows(table).map { row ->
            var mapped = row
            for ((column, aliases) in columns) {
                val value = row.text(column)
                // A newly downloaded identity has no local alias yet.
                val replacement = if (ids.toLocal) aliases[value] ?: value else aliases.resolve(value)
                if (replacement != value) {
                    changed = true
                    mapped = JsonObject(mapped + (column to JsonPrimitive(replacement)))
                }
            }
            mapped
        }
        if (changed) result[table] = JsonArray(rows)
    }
    rewrite("artists", "id" to ids.artists)
    rewrite("albums", "id" to ids.albums, "artistId" to ids.artists)
    rewrite("songs", "artistId" to ids.artists)
    rewrite("credits", "artistId" to ids.artists)
    rewrite("tracks", "albumId" to ids.albums)
    rewrite("releases", "albumId" to ids.albums)
    rewrite("seasons", "id" to ids.seasons)
    rewrite("episodes", "id" to ids.episodes, "seasonId" to ids.seasons)
    rewrite("seasonDetails", "seasonId" to ids.seasons)
    rewrite("episodeDetails", "episodeId" to ids.episodes)
    rewrite("episodeSources", "episodeId" to ids.episodes)
    rewrite("episodeWatches", "episodeId" to ids.episodes)
    return JsonObject(result)
}
