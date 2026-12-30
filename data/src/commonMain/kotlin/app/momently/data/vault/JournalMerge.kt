package app.momently.data.vault

import app.momently.media.VaultChange
import app.momently.media.VaultConflict
import kotlinx.serialization.json.*

private fun JsonObject.text(field: String) = get(field)?.jsonPrimitive?.contentOrNull

private val persistent = setOf(
    "movies", "games", "series", "songs", "seasons", "episodes", "albums", "artists",
    "movieWatches", "episodeWatches", "sessions", "listens", "episodeSources",
)

private fun key(table: String, row: JsonObject): List<String> {
    fun fields(vararg names: String) = names.map { checkNotNull(row.text(it)) }
    return when (table) {
        "movieDetails" -> fields("movieId")
        "seasonDetails" -> fields("seasonId")
        "episodeSources", "episodeDetails" -> fields("episodeId")
        "tracks", "credits", "musicDetails" -> fields("songId")
        "relations" -> fields("sourceId", "targetId").sorted()
        "releases" -> fields("songId", "albumId")
        "tags" -> fields("kind", "mediaId", "tag")
        "trash" -> fields("kind", "mediaId")
        "customFields" -> fields("kind", "mediaId", "name")
        else -> fields("id")
    }
}

private fun JsonObject.rows(table: String): Map<List<String>, JsonElement> {
    val rows = get(table)?.jsonArray?.map { it.jsonObject }.orEmpty()
    if (table == "credits") return rows.groupBy { key(table, it) }.mapValues { JsonArray(it.value) }
    return rows.associateBy { key(table, it) }.also { require(it.size == rows.size) }
}

private fun display(value: JsonElement?, field: String): String? = when (value) {
    null, JsonNull -> null
    is JsonPrimitive -> if (field == "rating") value.intOrNull?.let { (it / 2.0).toString() } else value.content
    is JsonObject -> listOf("title", "tag", "name", "date", "number", "type", "trashedAt")
        .firstNotNullOfOrNull(value::text) ?: value.toString().take(500)
    else -> value.toString().take(500)
}

internal class JournalMerge(local: String, remote: String?, base: String?) {
    private fun parse(text: String) = Json.parseToJsonElement(text).jsonObject
    private val theirs = remote?.let(::parse) ?: JsonObject(emptyMap())
    private val identities = JournalIdentities(parse(local), theirs, base?.let(::parse))
    private val ours = identities.normalizedLocal
    private val before = identities.normalizedBase
    private val tables = (ours.keys + theirs.keys + before?.keys.orEmpty()) - setOf("format", "version")
    private val titles = buildMap<String, String> {
        for (doc in listOf(theirs, ours)) {
            for (table in listOf("movies", "games", "series", "songs", "albums", "artists", "seasons", "episodes")) {
                doc[table]?.jsonArray?.forEach { element ->
                    val row = element.jsonObject
                    val parent = row.text("seriesId") ?: row.text("seasonId")
                    val label = row.text("title") ?: row.text("name") ?: (get(parent).orEmpty() + " · " + row.text("number"))
                    put(checkNotNull(row.text("id")), label)
                }
            }
        }
    }
    val conflicts = mutableListOf<VaultConflict>()
    val changes = mutableListOf<VaultChange>()

    init { resolve(null) }

    fun result(remoteKeys: Set<String>): Pair<String, String> {
        require(conflicts.map { it.key }.containsAll(remoteKeys))
        val merged = resolve(remoteKeys)
        return merged.toString() to identities.forLocal(merged).toString()
    }

    // Null remoteKeys is the preview pass. Neither pass writes to a store.
    private fun resolve(remoteKeys: Set<String>?): JsonObject {
        var sequence = 0
        val document = linkedMapOf("format" to ours.getValue("format"), "version" to ours.getValue("version"))
        for (table in tables) {
            val left = ours.rows(table)
            val right = theirs.rows(table)
            val base = before?.rows(table).orEmpty()
            val merged = mutableListOf<JsonElement>()
            for (id in left.keys + right.keys + base.keys) {
                val l = left[id]
                val r = right[id]
                val b = base[id]
                if (table in persistent && b != null) require(l != null && r != null)
                val row = (l ?: r ?: b) as? JsonObject
                val owner = listOf("movieId", "songId", "episodeId", "gameId", "mediaId", "seasonId", "sourceId")
                    .firstNotNullOfOrNull { row?.text(it) } ?: id[0]
                val title = titles[owner] ?: row?.text("title") ?: table
                fun choose(field: String, a: JsonElement?, c: JsonElement?, prior: JsonElement?): JsonElement? {
                    if (a == c) return a
                    val label = if (table == "customFields") title + " · " + id.last() else title
                    val default = when (field) {
                        "seenWithoutHistory", "positionTicks" -> JsonPrimitive(0)
                        "developer", "publisher", "genre", "note" -> JsonPrimitive("")
                        else -> null
                    }
                    val incoming = a == prior
                    if (incoming || c == prior) {
                        if (remoteKeys == null) changes += VaultChange(label, field, display(a ?: default, field),
                            display(c ?: default, field), incoming)
                        return if (incoming) c else a
                    }
                    val token = (sequence++).toString()
                    if (remoteKeys == null) conflicts += VaultConflict(token, label, field, display(a ?: default, field),
                        display(c ?: default, field))
                    return if (remoteKeys?.contains(token) == true) c else a
                }

                val chosen = when {
                    l == r -> l
                    // Treat relationships as a unit to prevent synthetic pairs or invalid credit order.
                    l is JsonObject && r is JsonObject && table !in setOf("relations", "tracks", "releases", "episodeSources") -> {
                        val origin = b as? JsonObject
                        buildJsonObject {
                            for (field in l.keys + r.keys + origin?.keys.orEmpty()) {
                                val value = choose(field, l[field], r[field], origin?.get(field))
                                if (value != null) put(field, value)
                            }
                        }
                    }
                    else -> choose(table, l, r, b)
                }
                when (chosen) {
                    null -> Unit
                    is JsonArray -> merged.addAll(chosen)
                    else -> merged.add(chosen)
                }
            }
            if (merged.isNotEmpty() || table in ours) document[table] = JsonArray(merged)
        }
        return JsonObject(document)
    }
}
