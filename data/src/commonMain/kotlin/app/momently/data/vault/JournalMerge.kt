package app.momently.data.vault

import app.momently.data.MANUAL_BACKLOG
import app.momently.media.GameStatus
import app.momently.media.MediaRef
import app.momently.media.VaultChange
import app.momently.media.VaultConflict
import kotlinx.serialization.json.*

private fun JsonObject.text(field: String) = get(field)?.jsonPrimitive?.contentOrNull

private val persistent = setOf(
    "movies", "games", "series", "songs", "seasons", "episodes", "albums", "artists",
    "movieWatches", "episodeWatches", "sessions", "listens", "episodeSources", "gameAliases", "workAliases",
    "artistProfiles", "albumProfiles", "albumListens", "movieEditions",
)

private fun key(table: String, row: JsonObject): List<String> {
    fun fields(vararg names: String) = names.map { checkNotNull(row.text(it)) }
    return when (table) {
        "artistProfiles" -> fields("artistId")
        "albumProfiles" -> fields("albumId")
        "movieDetails" -> fields("movieId")
        "seasonDetails" -> fields("seasonId")
        "episodeSources", "episodeDetails" -> fields("episodeId")
        "episodeMappings" -> {
            val source = row.getValue("candidate").jsonObject.getValue("key").jsonObject
            fields("seriesId") + listOf("source", "scope", "order", "id").map { checkNotNull(source.text(it)) }
        }
        "tracks", "credits", "musicDetails" -> fields("songId")
        "relations" -> fields("sourceId", "targetId").sorted()
        "releases" -> fields("songId", "albumId")
        "tags" -> fields("kind", "mediaId", "tag")
        "trash" -> fields("kind", "mediaId")
        "gameAliases" -> fields("alias")
        "workAliases" -> fields("kind", "alias")
        "workIdentities" -> fields("kind", "mediaId", "provider")
        "steamApps" -> fields("gameId")
        else -> fields("id")
    }
}

private fun JsonObject.rows(table: String): Map<List<String>, JsonElement> {
    val rows = get(table)?.jsonArray?.map {
        val row = it.jsonObject
        // Store metadata is recoverable from backups. Never relay player snapshots between accounts.
        if (table == "games" && ("steamTitles" in row || "steamAchievements" in row || "clientProgress" in row)) {
            JsonObject(row - "steamTitles" - "steamAchievements" - "clientProgress")
        } else row
    }.orEmpty()
    if (table == "credits") return rows.groupBy { key(table, it) }.mapValues { JsonArray(it.value) }
    return rows.associateBy { key(table, it) }.also { require(it.size == rows.size) }
}

private fun display(value: JsonElement?, field: String): String? = when (value) {
    null, JsonNull -> null
    is JsonPrimitive -> when {
        field == "rating" -> value.intOrNull?.let { (it / 2.0).toString() }
        field == "status" && value.content == MANUAL_BACKLOG -> GameStatus.BACKLOG.name
        else -> value.content
    }
    is JsonObject -> listOf("title", "tag", "name", "date", "number", "type", "trashedAt")
        .firstNotNullOfOrNull(value::text) ?: value.toString().take(500)
    else -> value.toString().take(500)
}

// An optional details row disappears when its last value is cleared. Compare effective fields
// so two first edits (or a clear and an unrelated edit) never discard one another.
private fun blankDetails(table: String, id: String): JsonObject? = when (table) {
    "movieDetails" -> buildJsonObject {
        put("movieId", id)
        for (field in listOf("originalTitle", "genres", "synopsis", "directors", "cast", "review")) put(field, "")
        put("premiereDate", JsonNull)
    }
    "episodeDetails" -> buildJsonObject {
        put("episodeId", id)
        put("title", "")
        put("airedOn", JsonNull)
    }
    "musicDetails" -> buildJsonObject {
        put("songId", id)
        put("genre", "")
        put("disc", JsonNull)
    }
    else -> null
}

private data class Field(val table: String, val key: List<String>, val name: String = table)

private data class CoupledChoice(
    val owner: String, val label: String, val local: String?, val remote: String?, val fields: List<Field>,
)

private fun JsonObject.index(table: String, id: String): Map<String, JsonObject> =
    get(table)?.jsonArray.orEmpty().associate { checkNotNull(it.jsonObject.text(id)) to it.jsonObject }

private class RecordingIndex(doc: JsonObject) {
    val songs = doc.index("songs", "id")
    val tracks = doc.index("tracks", "songId")
    private val details = doc.index("musicDetails", "songId")
    val guests = doc["credits"]?.jsonArray.orEmpty().groupBy(
        { it.jsonObject.text("songId") }, { checkNotNull(it.jsonObject.text("artistId")) },
    )
    val releases = doc["releases"]?.jsonArray.orEmpty().groupBy { it.jsonObject.text("songId") }

    fun placement(id: String, credits: Boolean, overlapping: Set<String>): Placement? {
        val artist = songs[id]?.text("artistId") ?: return null
        val related = releases[id].orEmpty().map { it.jsonObject }.filter { it.text("albumId") in overlapping }
        return Placement(
            artist, tracks[id], details[id]?.text("disc"), if (credits) guests[id].orEmpty() else emptyList(),
            related.associateBy { checkNotNull(it.text("albumId")) },
        )
    }
}

private data class Placement(
    val artist: String, val track: JsonObject?, val disc: String?, val guests: List<String>,
    val releases: Map<String, JsonObject>,
) {
    fun describe(titles: Map<String, String>) = buildString {
        append(titles.getValue(artist))
        if (guests.isNotEmpty()) append(guests.joinToString(", ", " + ") { titles.getValue(it) })
        fun album(row: JsonObject, disc: String?) {
            append(" · ").append(titles.getValue(checkNotNull(row.text("albumId"))))
            if (disc != null) append(" ◉ ").append(disc)
            row.text("position")?.let { append(" #").append(it) }
        }
        if (track != null) album(track, disc)
        for (release in releases.values) {
            append(" ↗")
            album(release, release.text("disc"))
        }
    }
}

// A recording cannot combine one side's main artist with the other side's incompatible
// album, disc, guest credit or secondary release. Group only the keys that could collide.
private fun recordingChoices(
    local: JsonObject, remote: JsonObject, base: JsonObject?, titles: Map<String, String>,
): List<CoupledChoice> = buildList {
    val left = RecordingIndex(local)
    val right = RecordingIndex(remote)
    val old = base?.let(::RecordingIndex)
    for ((id, song) in left.songs) {
        val artist = checkNotNull(song.text("artistId"))
        val other = right.songs[id]?.text("artistId") ?: continue
        val album = left.tracks[id]?.text("albumId")
        val alternate = right.tracks[id]?.text("albumId")
        if (artist == other && album == alternate) continue
        val credits = artist in right.guests[id].orEmpty() || other in left.guests[id].orEmpty()
        val primary = setOfNotNull(album, alternate)
        val overlap = (left.releases[id].orEmpty() + right.releases[id].orEmpty())
            .mapNotNull { it.jsonObject.text("albumId") }.filterTo(mutableSetOf()) { it in primary }
        val a = checkNotNull(left.placement(id, credits, overlap))
        val b = checkNotNull(right.placement(id, credits, overlap))
        val prior = old?.placement(id, credits, overlap)
        if (a == prior || b == prior) continue
        val fields = buildList {
            add(Field("songs", listOf(id), "artistId"))
            add(Field("tracks", listOf(id)))
            add(Field("musicDetails", listOf(id), "disc"))
            if (credits) add(Field("credits", listOf(id)))
            overlap.forEach { add(Field("releases", listOf(id, it))) }
        }
        add(CoupledChoice(id, "tracks", a.describe(titles), b.describe(titles), fields))
    }
}

// Both sides are valid snapshots. Where mixing two individually valid edits would violate a date
// invariant, let the user decide only that date pair, leaving unrelated notes and ratings alone.
private fun dateChoices(local: JsonObject, remote: JsonObject, base: JsonObject?): List<CoupledChoice> = buildList {
    fun JsonObject.movieDates(): Map<String, Pair<String?, String?>> {
        val details = index("movieDetails", "movieId")
        return index("movies", "id").mapValues { (id, row) -> row.text("year") to details[id]?.text("premiereDate") }
    }
    val localMovies = local.movieDates()
    val otherMovies = remote.movieDates()
    val priorMovies = base?.movieDates().orEmpty()
    for ((id, a) in localMovies) {
        val b = otherMovies[id] ?: continue
        if (a.first == b.first || a.second == null && b.second == null) continue
        if (a == priorMovies[id] || b == priorMovies[id]) continue
        add(CoupledChoice(id, "premiereDate", a.second ?: a.first, b.second ?: b.first, listOf(
            Field("movies", listOf(id), "year"), Field("movieDetails", listOf(id), "premiereDate"),
        )))
    }

    fun JsonObject.dates() = text("startedOn") to text("completedOn")
    fun invalid(start: String?, end: String?) = start != null && end != null && start > end
    fun Pair<String?, String?>.describe() = (first ?: "…") + " → " + (second ?: "…")
    val otherGames = remote.index("games", "id")
    val priorGames = base?.index("games", "id").orEmpty()
    for ((id, row) in local.index("games", "id")) {
        val a = row.dates()
        val b = otherGames[id]?.dates() ?: continue
        if (!invalid(a.first, b.second) && !invalid(b.first, a.second)) continue
        val prior = priorGames[id]?.dates()
        if (a == prior || b == prior) continue
        add(CoupledChoice(id, "startedOn", a.describe(), b.describe(), listOf(
            Field("games", listOf(id), "startedOn"), Field("games", listOf(id), "completedOn"),
        )))
    }
}

internal class JournalMerge(
    local: String, remote: String?, base: String?, matches: Map<MediaRef, MediaRef> = emptyMap(),
) {
    private fun parse(text: String) = JsonObject(Json.parseToJsonElement(text).jsonObject - "customFields")
    private val theirs = remote?.let(::parse) ?: JsonObject(emptyMap())
    private val identities = JournalIdentities(parse(local), theirs, base?.let(::parse), matches)
    private val ours = distinguishCuts(identities.normalizedLocal, theirs)
    private val before = identities.normalizedBase
    private val trash = JournalTrash(ours, theirs, before)
    private val tables = (ours.keys + theirs.keys + before?.keys.orEmpty()) - setOf("format", "version")
    private val titles = buildMap<String, String> {
        for (doc in listOf(theirs, ours)) {
            for (table in listOf("movies", "games", "series", "songs", "albums", "artists", "seasons", "episodes", "movieEditions")) {
                doc[table]?.jsonArray?.forEach { element ->
                    val row = element.jsonObject
                    val parent = row.text("seriesId") ?: row.text("seasonId")
                    val label = row.text("customTitle")?.takeIf(String::isNotBlank) ?: row.text("title")
                        ?: row.text("name") ?: (get(parent).orEmpty() + " · " + row.text("number"))
                    put(checkNotNull(row.text("id")), label)
                }
            }
        }
    }
    private val coupled = recordingChoices(ours, theirs, before, titles) + dateChoices(ours, theirs, before)
    private val albumNames = (theirs.index("albums", "id") + ours.index("albums", "id")).mapValues { (_, row) ->
        listOfNotNull(titles[row.text("artistId")], row.text("title")).joinToString(" · ")
    }

    // Show the relationship itself, not its serialized SQL keys.
    private fun preview(value: JsonElement?, field: String): String? = when {
        value == null || value == JsonNull -> null
        field == "artistId" || field == "avatar" || field == "editionId" -> titles[value.jsonPrimitive.content]
        field == "holdings" && value is JsonObject -> value.holdingLabel()
        field == "origins" && value is JsonObject -> value.factLabel()
        field == "episodeMappings" && value is JsonObject -> {
            val candidate = value.getValue("candidate").jsonObject
            val identity = candidate.getValue("key").jsonObject
            val source = listOf("source", "scope", "order", "id").joinToString(" · ") { identity.text(it).orEmpty() }
            val hint = "S" + candidate.text("season") + "E" + candidate.text("number")
            val targets = value.getValue("episodeIds").jsonArray.joinToString(", ") {
                titles.getValue(it.jsonPrimitive.content)
            }
            listOfNotNull(source, hint, candidate["facts"]?.jsonObject?.text("title")).joinToString(" · ") +
                " → " + targets
        }
        field == "artistProfiles" && value is JsonObject -> titles[value.text("artistId")]
        field == "albumProfiles" && value is JsonObject -> albumNames[value.text("albumId")]
        field == "credits" -> value.jsonArray.joinToString(", ") { titles[it.jsonObject.text("artistId")].orEmpty() }
        (field == "tracks" || field == "releases") && value is JsonObject -> buildString {
            append(albumNames[value.text("albumId")])
            value.text("disc")?.let { append(" ◉ ").append(it) }
            value.text("position")?.let { append(" #").append(it) }
        }
        field == "steamApps" && value is JsonObject -> value.text("appId")
        field == "workIdentities" && value is JsonObject -> value.text("provider") + " · " + value.text("externalId")
        field in setOf("gameAliases", "workAliases") && value is JsonObject -> value.text("alias")
        field == "relations" && value is JsonObject -> listOfNotNull(
            titles[value.text("sourceId")], value.text("type"), titles[value.text("targetId")],
        ).joinToString(" → ")
        else -> display(value, field)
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
        val decisions = mutableMapOf<Field, Boolean>()
        for (choice in coupled) {
            val token = (sequence++).toString()
            if (remoteKeys == null) conflicts += VaultConflict(
                token, titles.getValue(choice.owner), choice.label, choice.local, choice.remote,
            )
            for (field in choice.fields) decisions[field] = remoteKeys?.contains(token) == true
        }
        val document = linkedMapOf("format" to ours.getValue("format"), "version" to ours.getValue("version"))
        for (table in tables) {
            val left = ours.rows(table)
            val right = theirs.rows(table)
            val base = before?.rows(table).orEmpty()
            val merged = mutableListOf<JsonElement>()
            for (id in left.keys + right.keys + base.keys) {
                val blank = blankDetails(table, id.first())
                val l = left[id] ?: blank
                val r = right[id] ?: blank
                val b = base[id] ?: blank
                if (table in persistent && b != null) require(l != null && r != null)
                val row = (l ?: r ?: b) as? JsonObject
                val owner = when (table) {
                    "albumProfiles", "albumListens" -> row?.text("albumId")
                    "artistProfiles" -> row?.text("artistId")
                    "episodeMappings" -> row?.text("seriesId")
                    else -> listOf("movieId", "songId", "episodeId", "gameId", "mediaId", "seasonId", "sourceId")
                        .firstNotNullOfOrNull { row?.text(it) }
                } ?: id[0]
                val title = if (table == "movieEditions" && l != null && r != null) {
                    listOfNotNull(titles[owner], row?.text("name")).joinToString(" · ")
                } else titles[owner] ?: row?.text("title") ?: table
                fun choose(field: String, a: JsonElement?, c: JsonElement?, prior: JsonElement?): JsonElement? {
                    if (a == c) return a
                    if (decisions.isNotEmpty()) {
                        decisions[Field(table, id, field)]?.let { return if (it) c else a }
                    }
                    val label = if (field == "name" && table == "movieEditions") "edition" else field
                    val default = when (field) {
                        "seenWithoutHistory", "positionTicks" -> JsonPrimitive(0)
                        "developer", "publisher", "genre", "note", "customTitle" -> JsonPrimitive("")
                        else -> null
                    }
                    // Concurrent creation of the same numbered episode has a zero-progress
                    // baseline. A watch and an independently saved resume point can coexist.
                    val origin = when {
                        table == "episodes" && field == "progressMinutes" && b == null -> JsonPrimitive(0)
                        // Unfilled fields can accept the other device's initial value.
                        // Two different explicit scores or notes still conflict.
                        table in setOf("games", "albumProfiles", "artistProfiles") && b == null -> when (field) {
                            "rating", "avatar" -> JsonNull
                            "favorite", "priorMinutes" -> JsonPrimitive(0)
                            "notes", "edition", "review", "aliases", "bio", "source" -> JsonPrimitive("")
                            "status" -> JsonPrimitive("BACKLOG")
                            else -> prior
                        }
                        else -> prior
                    }
                    val incoming = a == origin
                    if ((incoming || c == origin) && !trash.conflicts(
                        table, id, field, l as? JsonObject, r as? JsonObject, b as? JsonObject,
                    )) {
                        if (remoteKeys == null) changes += VaultChange(title, label, preview(a ?: default, field),
                            preview(c ?: default, field), incoming)
                        return if (incoming) c else a
                    }
                    val token = (sequence++).toString()
                    if (remoteKeys == null) conflicts += VaultConflict(token, title, label, preview(a ?: default, field),
                        preview(c ?: default, field))
                    return if (remoteKeys?.contains(token) == true) c else a
                }

                val chosen = when {
                    l == r -> l
                    // Treat relationships as a unit to prevent synthetic pairs or invalid credit order.
                    l is JsonObject && r is JsonObject && table !in setOf(
                        "relations", "tracks", "releases", "episodeSources", "episodeMappings", "steamApps", "workIdentities", "workAliases",
                    ) -> {
                        val origin = b as? JsonObject
                        buildJsonObject {
                            for (field in l.keys + r.keys + origin?.keys.orEmpty()) {
                                if (table == "games" && field == "origins") continue
                                val value = if (table == "games" && field == "holdings") {
                                    mergeHoldings(l[field], r[field], origin?.get(field)) { here, there, previous ->
                                        choose(field, here, there, previous)
                                    }
                                } else choose(field, l[field], r[field], origin?.get(field))
                                if (value != null) put(field, value)
                            }
                        }.let { selected ->
                            if (table != "games") selected else selected.withFactOrigins(l, r, origin) { a, c, previous ->
                                choose("origins", a, c, previous)
                            }
                        }
                    }
                    else -> choose(table, l, r, b)
                }
                if (chosen == blank) continue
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
