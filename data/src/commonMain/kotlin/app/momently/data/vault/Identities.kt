package app.momently.data.vault

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** Compare in the remote ID namespace, then write back in this device's ID namespace.
 * Match immutable catalog keys and unambiguous store editions. Titles and activity IDs never
 * identify duplicate works. A previously accepted game alias survives relinking and renaming.
 */
internal class JournalIdentities(val local: JsonObject, remote: JsonObject, base: JsonObject?) {
    val normalizedLocal: JsonObject
    val normalizedBase: JsonObject?
    private val localIds: JournalIds

    init {
        val keys = JournalKeys(GameIndex(remote), listOfNotNull(remote, local, base))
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

private data class StoreEdition(
    val product: Pair<String, String>, val platform: String, val edition: String, val roles: Set<String>,
)

// Match only one-to-one candidates across documents. Multiple copies in one library are
// intentional until the user decides otherwise. A variant is never matched to its base.
private class GameIndex(doc: JsonObject) {
    private val games = doc.rows("games").associateBy { it.text("id") }
    private val aliases = doc.rows("gameAliases").groupBy({ it.text("gameId") }, { it.text("alias") })
    private val owner = buildMap {
        for (id in games.keys) {
            put(id, id)
            for (alias in aliases[id].orEmpty()) put(alias, id)
        }
    }
    private val editions: Map<StoreEdition, String>
    init {
        val roles = doc.rows("relations").filter { it.text("type") != "OTHER_PLATFORM" }
            .groupBy({ it.text("sourceId") }, { it.text("type") })
        val pages = doc.rows("steamApps").associate { it.text("gameId") to ("STEAM" to it.text("appId")) }
        val candidates = games.mapNotNull { (id, game) ->
            val claims = game.rows("holdings").map { holding ->
                val item = holding.getValue("item").jsonObject
                item.text("store") to item.text("externalId")
            }
            // Multiple accounts may agree about a product. Contradictory links are ambiguous.
            val product = (claims + listOfNotNull(pages[id])).distinct().singleOrNull() ?: return@mapNotNull null
            StoreEdition(product, game.getValue("platform").jsonPrimitive.content,
                game.getValue("edition").jsonPrimitive.content, roles[id].orEmpty().toSet()) to id
        }
        editions = candidates.groupBy({ it.first }, { it.second }).mapNotNull { (key, values) ->
            values.singleOrNull()?.let { key to it }
        }.toMap()
    }

    fun match(remote: GameIndex): Map<String, String> {
        val matched = mutableMapOf<String, String>()
        val occupied = mutableSetOf<String>()
        for ((name, id) in owner) {
            val existing = remote.owner[name] ?: continue
            // Never publish a document that joins two existing games through conflicting aliases.
            if (id !in matched) require(occupied.add(existing))
            require(matched.getOrPut(id) { existing } == existing)
        }
        for ((edition, id) in editions) {
            val other = remote.editions[edition] ?: continue
            if (id !in matched && occupied.add(other)) matched[id] = other
        }
        return games.keys.associateWith { matched[it] ?: it }
    }
}

// Once promoted to an independent profile, names and artist assignments become editable.
// Include every side in the decision so the first rename still matches the old baseline ID.
private sealed interface CatalogKey {
    data class Profile(val id: String) : CatalogKey
    data class Legacy(val name: String, val artist: String? = null) : CatalogKey
}

private class JournalKeys(private val remoteGames: GameIndex, private val documents: List<JsonObject>) {
    private fun profiles(table: String, field: String) =
        documents.flatMap { doc -> doc.rows(table).map { it.text(field) } }.toSet()
    private val artistProfiles = profiles("artistProfiles", "artistId")
    private val albumProfiles = profiles("albumProfiles", "albumId")
    private val artists = NaturalKey<CatalogKey>()
    private val albums = NaturalKey<CatalogKey>()
    private val seasons = NaturalKey<Pair<String, Long>>()
    private val episodes = NaturalKey<Pair<String, Long>>()
    private val origins = mutableMapOf<String, Pair<String, String>>()
    private val sourceEpisodes = mutableMapOf<Pair<String, String>, String>()
    private val products = mutableMapOf<List<String>, String>()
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
        val artistIds = artists.index(doc.rows("artists")) {
            val id = it.text("id")
            if (id in artistProfiles) CatalogKey.Profile(id) else CatalogKey.Legacy(it.text("name"))
        }
        val albumIds = albums.index(doc.rows("albums")) {
            val id = it.text("id")
            val artist = artistIds.resolve(it.text("artistId"))
            if (id in albumProfiles) CatalogKey.Profile(id) else CatalogKey.Legacy(it.text("title"), artist)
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
        checkOwners(doc, "movieEditions", "movieId")
        checkOwners(doc, "movieWatches", "movieId")
        checkOwners(doc, "episodeWatches", "episodeId", episodeIds)
        val gameIds = GameIndex(doc).match(remoteGames)
        for (game in doc.rows("games")) {
            val owner = gameIds.resolve(game.text("id"))
            for (holding in game.rows("holdings")) {
                require(products.getOrPut(holding.holdingKey()) { owner } == owner)
            }
        }
        checkOwners(doc, "sessions", "gameId", gameIds)
        checkOwners(doc, "listens", "songId")
        checkOwners(doc, "albumListens", "albumId", albumIds)
        return JournalIds(artistIds, albumIds, seasonIds, episodeIds, gameIds)
    }
}

private class JournalIds(
    val artists: Map<String, String>,
    val albums: Map<String, String>,
    val seasons: Map<String, String>,
    val episodes: Map<String, String>,
    val games: Map<String, String>,
    val toLocal: Boolean = false,
) {
    fun inverse(): JournalIds {
        fun Map<String, String>.invert() = entries.associate { it.value to it.key }
        return JournalIds(artists.invert(), albums.invert(), seasons.invert(), episodes.invert(), games.invert(), toLocal = true)
    }
}

private fun JsonObject.remap(ids: JournalIds): JsonObject {
    val result = toMutableMap()
    fun rewrite(table: String, vararg columns: Pair<String, Map<String, String>>, gamesOnly: Boolean = false) {
        if (table !in this) return
        var changed = false
        val rows = rows(table).map { row ->
            if (gamesOnly && row.text("kind") != "GAME") return@map row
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
    rewrite("games", "id" to ids.games)
    rewrite("sessions", "gameId" to ids.games)
    rewrite("steamApps", "gameId" to ids.games)
    rewrite("relations", "sourceId" to ids.games, "targetId" to ids.games)
    rewrite("tags", "mediaId" to ids.games, gamesOnly = true)
    rewrite("trash", "mediaId" to ids.games, gamesOnly = true)
    // Swapping a primary ID with one of its aliases preserves the complete identity set.
    if (ids.games.any { it.key != it.value }) {
        val aliases = rows("gameAliases").groupBy { it.text("gameId") }
        val mapped = rows("games").flatMap { row ->
            val id = row.text("id")
            val newId = ids.games[id] ?: id
            (aliases[id].orEmpty().map { it.text("alias") } + id).filter { it != newId }.map { alias ->
                JsonObject(mapOf("gameId" to JsonPrimitive(newId), "alias" to JsonPrimitive(alias)))
            }
        }
        result["gameAliases"] = JsonArray(mapped)
    }
    rewrite("artists", "id" to ids.artists)
    rewrite("albums", "id" to ids.albums, "artistId" to ids.artists)
    rewrite("artistProfiles", "artistId" to ids.artists)
    rewrite("albumProfiles", "albumId" to ids.albums)
    rewrite("albumListens", "albumId" to ids.albums)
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
    if ("episodeMappings" in this) {
        result["episodeMappings"] = JsonArray(rows("episodeMappings").map { row ->
            // A split assignment is a set, independent of either device's local UUID ordering.
            val targets = row.getValue("episodeIds").jsonArray.map {
                val id = it.jsonPrimitive.content
                if (ids.toLocal) ids.episodes[id] ?: id else ids.episodes.resolve(id)
            }.sorted()
            JsonObject(row + ("episodeIds" to JsonArray(targets.map { JsonPrimitive(it) })))
        })
    }
    return JsonObject(result)
}
