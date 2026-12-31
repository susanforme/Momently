package app.momently.media

enum class MatchMode { SMART, STRICT, CUSTOM }
enum class MatchField { YEAR, CREATOR, COUNTRY, ALBUM, TRACK }

data class MatchPolicy(
    val mode: MatchMode = MatchMode.SMART,
    val fields: Map<MediaKind, List<MatchField>> = emptyMap(),
    val ask: Boolean = true,
)

fun matchFields(kind: MediaKind): List<MatchField> = when (kind) {
    MediaKind.MOVIE -> listOf(MatchField.YEAR, MatchField.CREATOR)
    MediaKind.GAME -> listOf(MatchField.YEAR, MatchField.CREATOR)
    MediaKind.SERIES -> listOf(MatchField.YEAR, MatchField.COUNTRY, MatchField.CREATOR)
    MediaKind.MUSIC -> listOf(MatchField.CREATOR, MatchField.ALBUM, MatchField.TRACK)
}

enum class WorkMatch { SAME, LIKELY, POSSIBLE, CONFLICT, DIFFERENT }

private val trailingYear = Regex("""\s*\(((?:18|19|20|21)\d{2})\)\s*$""")
private fun String.halfWidth() = buildString(length) {
    for (c in this@halfWidth) append(if (c in '！'..'～') c - 0xfee0 else c)
}

/** Comparison only. Never modify stored labels or use normalized strings as stable IDs. */
fun String.matchName(): String = buildString(length) {
    for (c in this@matchName.halfWidth().lowercase()) {
        if (c.isLetterOrDigit() || c.isSurrogate()) append(c.simplifiedForLookup())
    }
}

data class WorkKey(
    val kind: MediaKind,
    val title: String,
    val id: String = "",
    val aliases: Set<String> = emptySet(),
    val year: Int? = null,
    val creator: String = "",
    val country: String = "",
    val platform: String = "",
    val edition: String = "",
    val album: String = "",
    val disc: Int? = null,
    val track: Int? = null,
    val external: Map<ProviderId, String> = emptyMap(),
    val roles: Set<String> = emptySet(),
) {
    internal val releaseYear = year ?: trailingYear.find(title.halfWidth())?.groupValues?.get(1)?.toIntOrNull()
    internal val derivedRoles = if (GameRelationType.OTHER_PLATFORM.name in roles) {
        roles - GameRelationType.OTHER_PLATFORM.name
    } else roles
    val names: Set<String> by lazy {
        buildSet {
            for (name in aliases + title) {
                val key = trailingYear.replace(name.halfWidth(), "").matchName()
                if (key.isNotEmpty()) add(key)
            }
        }
    }
}

fun Movie.workKey() = WorkKey(MediaKind.MOVIE, title, id, setOf(details.originalTitle),
    year ?: details.premiereDate?.year, details.directors)

fun Game.workKey() = WorkKey(MediaKind.GAME, details.title, id, setOf(details.customTitle),
    year = details.releaseDate?.year, creator = details.developer, platform = details.platform, edition = details.edition)

fun SeriesEntry.workKey() = WorkKey(MediaKind.SERIES, details.title, id)

fun Song.workKey() = details.workKey(id)
fun SongDraft.workKey(id: String = "") = WorkKey(MediaKind.MUSIC, title, id,
    creator = artist, album = album, disc = disc, track = track)

fun WorkKey.withSource(source: MetadataCandidate?): WorkKey {
    if (source == null) return this
    val screen = source.screen
    return copy(
        aliases = aliases + source.title + screen?.original.orEmpty() + screen?.aliases.orEmpty(),
        year = year ?: screen?.date?.take(4)?.toIntOrNull(),
        creator = creator.ifBlank { screen?.creators.orEmpty() },
        country = country.ifBlank { screen?.countries.orEmpty() },
        external = external + (source.provider to source.externalId),
    )
}

fun WorkKey.withSources(sources: List<MetadataCandidate>) =
    sources.fold(this) { key, source -> key.withSource(source) }

private fun MatchPolicy.evidence(kind: MediaKind): List<MatchField> {
    val supported = matchFields(kind)
    return if (mode == MatchMode.CUSTOM) fields[kind]?.filter { it in supported } ?: supported else supported
}

private fun WorkKey.value(field: MatchField): String? = when (field) {
    MatchField.YEAR -> releaseYear?.toString()
    MatchField.CREATOR -> creator.matchName()
    MatchField.COUNTRY -> country.matchName()
    MatchField.ALBUM -> album.matchName()
    MatchField.TRACK -> if (disc != null || track != null) "$disc/$track" else null
}?.takeIf { it.isNotEmpty() }

/** Only a stable ID or a scoped provider ID can produce SAME. Text only proposes a review. */
fun matchWorks(a: WorkKey, b: WorkKey, policy: MatchPolicy = MatchPolicy()): WorkMatch {
    if (a.kind != b.kind) return WorkMatch.DIFFERENT
    val sameId = a.id.isNotBlank() && a.id == b.id
    var equal = false
    var conflict = false
    for ((provider, key) in a.external) {
        val other = b.external[provider] ?: continue
        if (key.isBlank() || other.isBlank()) continue
        if (key == other) equal = true else conflict = true
    }
    if (a.kind == MediaKind.GAME && a.derivedRoles != b.derivedRoles) {
        return if (sameId) WorkMatch.CONFLICT else WorkMatch.DIFFERENT
    }
    if (sameId) return if (conflict) WorkMatch.CONFLICT else WorkMatch.SAME
    // A product can be linked to multiple platform/edition rows. Keep the rows distinct.
    if (a.kind == MediaKind.GAME && (!a.platform.trim().equals(b.platform.trim(), true) ||
            !a.edition.trim().equals(b.edition.trim(), true))) return WorkMatch.DIFFERENT
    if (equal) return if (conflict) WorkMatch.CONFLICT else WorkMatch.SAME
    if (policy.mode == MatchMode.STRICT || a.names.none { it in b.names }) return WorkMatch.DIFFERENT
    val evidence = policy.evidence(a.kind)
    var corroborated = false
    for ((index, field) in evidence.withIndex()) {
        val left = a.value(field)
        val right = b.value(field)
        if (left == null || right == null) {
            if (field == MatchField.TRACK && left != right) return WorkMatch.DIFFERENT
            continue
        }
        if (left != right) return WorkMatch.DIFFERENT
        if (index == 0 || policy.mode == MatchMode.SMART) corroborated = true
    }
    return when {
        conflict -> WorkMatch.CONFLICT
        corroborated -> WorkMatch.LIKELY
        else -> WorkMatch.POSSIBLE
    }
}

data class WorkPair(val first: WorkKey, val second: WorkKey, val match: WorkMatch)
const val MAX_WORK_PAIRS = 500

/** Index names and external IDs separately. Stop before materializing an unbounded pair list. */
fun scanWorkMatches(
    works: List<WorkKey>,
    policy: MatchPolicy = MatchPolicy(),
    limit: Int = MAX_WORK_PAIRS,
): List<WorkPair> {
    if (limit <= 0) return emptyList()
    val index = mutableMapOf<Triple<MediaKind, ProviderId?, String>, MutableList<Int>>()
    val pairs = mutableListOf<WorkPair>()
    for ((i, work) in works.withIndex()) {
        val candidates = mutableSetOf<Int>()
        fun indexBy(provider: ProviderId?, value: String) {
            if (value.isBlank()) return
            val bucket = index.getOrPut(Triple(work.kind, provider, value)) { mutableListOf() }
            candidates.addAll(bucket)
            bucket.add(i)
        }
        work.external.forEach { (provider, id) -> indexBy(provider, id) }
        if (policy.mode != MatchMode.STRICT) work.names.forEach { indexBy(null, it) }
        for (j in candidates) {
            val earlier = works[j]
            if (work.id.isNotBlank() && work.id == earlier.id) continue
            val match = matchWorks(earlier, work, policy)
            if (match == WorkMatch.DIFFERENT) continue
            pairs.add(WorkPair(earlier, work, match))
            if (pairs.size == limit) return pairs
        }
    }
    return pairs
}
