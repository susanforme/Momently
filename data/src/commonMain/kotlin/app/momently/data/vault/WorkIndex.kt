package app.momently.data.vault

import app.momently.data.scopedIdentity
import app.momently.data.roleKey
import app.momently.media.*
import kotlinx.serialization.json.*

internal val workTables = mapOf("MOVIE" to "movies", "GAME" to "games", "SERIES" to "series", "MUSIC" to "songs")

private fun JsonObject.value(name: String) = get(name)?.jsonPrimitive?.contentOrNull.orEmpty()
private fun JsonObject.list(table: String) = get(table)?.jsonArray.orEmpty().map { it.jsonObject }
private fun JsonObject.ref() = MediaRef(MediaKind.valueOf(value("kind")), value("mediaId"))
private val WorkKey.ref get() = MediaRef(kind, id)
private fun checkMatch(valid: Boolean) { if (!valid) throw WorkIdentityConflict() }

// Index public references and accepted UUID aliases separately from human-readable names.
// Only fields present in a record backup are used. No lookup or provider payload is required.
internal class WorkIndex(doc: JsonObject) {
    private val roles = doc.list("relations").filter { it.value("type") != "OTHER_PLATFORM" }
        .groupBy({ it.value("sourceId") }, { it.value("type") }).mapValues { it.value.toSet() }
    private val workAliases = doc.list("workAliases").groupBy({ it.ref() }, { it.value("alias") }) +
        doc.list("gameAliases").groupBy({ MediaRef(MediaKind.GAME, it.value("gameId")) }, { it.value("alias") })
    val works: Map<MediaRef, WorkKey> = buildMap {
        val links = doc.list("workIdentities").groupBy { it.ref() }
        val steam = doc.list("steamApps").associate { it.value("gameId") to it.value("appId") }
        fun index(table: String, key: String) = doc.list(table).associateBy { it.value(key) }
        val details = index("movieDetails", "movieId")
        val tracks = index("tracks", "songId")
        val albums = index("albums", "id")
        val artists = index("artists", "id")
        val music = index("musicDetails", "songId")
        for ((name, table) in workTables) for (row in doc.list(table)) {
            val kind = MediaKind.valueOf(name)
            val id = row.value("id")
            val ref = MediaRef(kind, id)
            val title = row.value("title")
            val external = links[ref].orEmpty().associate { ProviderId.valueOf(it.value("provider")) to it.value("externalId") }
            val work = when (kind) {
                MediaKind.MOVIE -> WorkKey(kind, title, id, setOfNotNull(details[id]?.value("originalTitle")),
                    row.value("year").toIntOrNull() ?: details[id]?.value("premiereDate")?.take(4)?.toIntOrNull(),
                    details[id]?.value("directors").orEmpty())
                MediaKind.SERIES -> WorkKey(kind, title, id)
                MediaKind.GAME -> WorkKey(kind, title, id, setOf(row.value("customTitle")),
                    row.value("releaseDate").take(4).toIntOrNull(), row.value("developer"),
                    platform = row.value("platform"), edition = row.value("edition"),
                    roles = this@WorkIndex.roles[id].orEmpty())
                MediaKind.MUSIC -> WorkKey(kind, title, id,
                    creator = artists[row.value("artistId")]?.value("name").orEmpty(),
                    album = albums[tracks[id]?.value("albumId")]?.value("title").orEmpty(),
                    disc = music[id]?.value("disc")?.toIntOrNull(), track = tracks[id]?.value("position")?.toIntOrNull())
            }
            val app = if (kind != MediaKind.GAME) null else steam[id] ?: row.list("holdings").mapNotNull {
                val item = it.getValue("item").jsonObject
                item.value("externalId").takeIf { item.value("store") == "STEAM" }
            }.distinct().singleOrNull()
            put(ref, work.copy(external = if (app == null) external else external + (ProviderId.STEAM to app)))
        }
    }
    private fun WorkKey.ids() = workAliases[ref].orEmpty() + id
    private val owners = buildMap {
        for (work in works.values) for (id in work.ids()) put(MediaRef(work.kind, id), work.ref)
    }
    private fun WorkKey.keys() = external.filterKeys { it != ProviderId.STEAM }.map { (provider, key) ->
        scopedIdentity(kind.name, provider.name, key, platform, edition, roles.roleKey())
    }
    private val references = works.values.flatMap { work -> work.keys().map { it to work.ref } }.toMap()

    // First use UUIDs, aliases and scoped strong keys. Manual matches must be one-to-one.
    // Steam products are resolved by GameIndex which also considers account holdings.
    fun align(remote: WorkIndex, games: Map<String, String>, chosen: Map<MediaRef, MediaRef>): Map<String, Map<String, String>> {
        val picked = chosen.entries.associate { (remoteRef, here) -> here to remoteRef }
        checkMatch(picked.size == chosen.size && picked.keys.all { it in works })
        val occupied = mutableSetOf<MediaRef>()
        val result = workTables.keys.associateWith { mutableMapOf<String, String>() }
        for ((ref, work) in works) {
            val targets = mutableSetOf<MediaRef>()
            for (id in work.ids()) remote.owners[MediaRef(work.kind, id)]?.let(targets::add)
            val stable = targets.isNotEmpty()
            if (ref.kind == MediaKind.GAME) {
                val target = MediaRef(ref.kind, games.getValue(ref.id))
                if (target in remote.works) targets.add(target)
            }
            for (key in work.keys()) remote.references[key]?.let(targets::add)
            picked[ref]?.let {
                checkMatch(it in remote.works && targets.isEmpty())
                targets.add(it)
            }
            checkMatch(targets.size <= 1)
            val target = targets.singleOrNull()
            if (target != null) {
                val other = remote.works.getValue(target)
                checkMatch(occupied.add(target) && ref.kind == target.kind)
                // A known UUID may have been explicitly relinked on one device. Its new
                // provider value is reviewed as a whole by the three-way merge.
                if (!stable) {
                    checkMatch(work.external.none { (p, id) -> other.external[p]?.let { it != id } == true })
                    checkMatch(work.roles == other.roles)
                }
            }
            result.getValue(ref.kind.name)[ref.id] = target?.id ?: ref.id
        }
        return result
    }
}

internal fun suggestedWorkMatches(local: String, remote: String, policy: MatchPolicy): List<WorkPair> {
    if (!policy.ask || policy.mode == MatchMode.STRICT) return emptyList()
    val left = Json.parseToJsonElement(local).jsonObject
    val right = Json.parseToJsonElement(remote).jsonObject
    val here = WorkIndex(left)
    val there = WorkIndex(right)
    val aligned = here.align(there, GameIndex(left).match(GameIndex(right)), emptyMap())
    val taken = mutableSetOf<MediaRef>()
    val index = mutableMapOf<Pair<MediaKind, String>, MutableList<WorkKey>>()
    for ((ref, work) in here.works) {
        val target = MediaRef(ref.kind, aligned.getValue(ref.kind.name).getValue(ref.id))
        if (target in there.works) taken += target
        else for (name in work.names) index.getOrPut(ref.kind to name) { mutableListOf() }.add(work)
    }
    val pairs = mutableListOf<WorkPair>()
    for ((ref, work) in there.works) {
        if (ref in taken) continue
        val seen = mutableSetOf<String>()
        for (name in work.names) for (other in index[ref.kind to name].orEmpty()) {
            if (!seen.add(other.id)) continue
            val match = matchWorks(other, work, policy)
            if (match == WorkMatch.LIKELY || match == WorkMatch.POSSIBLE) pairs.add(WorkPair(other, work, match))
            if (pairs.size == MAX_WORK_PAIRS) return pairs
        }
    }
    return pairs
}
