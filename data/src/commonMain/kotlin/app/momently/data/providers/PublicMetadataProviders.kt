package app.momently.data.providers

import app.momently.media.EntrySuggestion
import app.momently.media.WikiFacts
import kotlinx.datetime.LocalDate
import app.momently.media.MediaKind
import app.momently.media.MetadataCandidate
import app.momently.media.MetadataProvider
import app.momently.media.ProviderId
import app.momently.media.ReleaseCover
import app.momently.media.RecordingRelease
import app.momently.media.ReleasePage
import app.momently.media.TrackLocation
import app.momently.media.validReleaseLabel
import app.momently.media.ScreenPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.time.TimeMark
import kotlin.time.TimeSource

private const val RESULT_LIMIT = 12

// Shared across adapters and windows. Serialize requests and space their starts,
// even when the previous HTTP call failed or the waiting screen went away.
internal class RequestGate(private val intervalMs: Long) {
    private val mutex = Mutex()
    private var started: TimeMark? = null

    suspend fun get(http: MetadataHttp, url: String, parameters: Map<String, String>): JsonElement =
        read { http.get(url, parameters) }

    suspend fun read(request: suspend () -> String): JsonElement {
        val response = mutex.withLock {
            started?.let { delay(intervalMs - it.elapsedNow().inWholeMilliseconds) }
            started = TimeSource.Monotonic.markNow()
            request()
        }
        return Json.parseToJsonElement(response)
    }
}

internal val wikiGate = RequestGate(400)
internal suspend fun wikiSearch(http: MetadataHttp, parameters: Map<String, String>): JsonElement =
    wikiGate.get(http, "https://www.wikidata.org/w/api.php", parameters)

private val tvGate = RequestGate(550)
private val musicGate = RequestGate(1100)

internal fun JsonElement.results(key: String? = null): Sequence<JsonObject> {
    val rows = if (key == null) this else (this as? JsonObject)?.get(key)
    check(rows is JsonArray) { "Invalid metadata response" }
    return rows.asSequence().filterIsInstance<JsonObject>()
}

internal fun JsonObject.field(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()

private val tags = Regex("<[^<>]*>")
private val spaces = Regex("\\s+")

internal fun String.plain(): String = take(2048)
    .replace("&lt;", "<").replace("&gt;", ">")
    .replace(tags, " ").replace("&amp;", "&").replace("&#39;", "'")
    .replace("&quot;", "\"").replace("&nbsp;", " ")
    .replace(spaces, " ").trim()

private fun Sequence<MetadataCandidate>.limited() =
    distinctBy { it.externalId }.take(RESULT_LIMIT).toList()

private val itemId = Regex("Q[1-9][0-9]{0,17}")
private val languageTag = Regex("[a-zA-Z]{2,3}(-[a-zA-Z0-9]{2,8})*")

/** Item search is intentionally not restricted by media type. The user confirms the match. */
internal class WikidataProvider(private val http: MetadataHttp) : MetadataProvider {
    override val id = ProviderId.WIKIDATA

    override suspend fun search(kind: MediaKind, query: String, language: String): List<MetadataCandidate> {
        val term = query.trim()
        if (term.isEmpty()) return emptyList()
        val locale = if (language.substringBefore('-').equals("zh", ignoreCase = true)) "zh-hans" else "en"
        val response = wikiGate.get(
            http, "https://www.wikidata.org/w/api.php",
            mapOf(
                "action" to "wbsearchentities", "format" to "json", "type" to "item",
                "language" to locale, "uselang" to locale, "search" to term, "limit" to RESULT_LIMIT.toString(),
            ),
        )
        return response.results("search").mapNotNull { row ->
            val key = row.field("id").takeIf(itemId::matches) ?: return@mapNotNull null
            val display = row["display"] as? JsonObject
            val label = display?.get("label") as? JsonObject
            val description = display?.get("description") as? JsonObject
            val title = label?.field("value").orEmpty().ifBlank { row.field("label") }.plain()
            if (title.isEmpty()) return@mapNotNull null
            MetadataCandidate(
                id, key, title,
                description?.field("value").orEmpty().ifBlank { row.field("description") }.plain(),
                label?.field("language")?.takeIf(languageTag::matches) ?: locale,
                "https://www.wikidata.org/wiki/$key",
            )
        }.limited()
    }
}

internal suspend fun tvMazeEpisodeList(http: MetadataHttp, showId: String): JsonElement =
    tvGate.get(http, "https://api.tvmaze.com/shows/$showId/episodes", emptyMap())

private fun tvPosterPath(size: String) =
    Regex("https://static[.]tvmaze[.]com/uploads/images/$size/[0-9]+/[0-9]+[.](jpg|png)")

private val tvPoster = tvPosterPath("medium_portrait")
private val tvOriginal = tvPosterPath("original_untouched")

private fun JsonObject.showPoster() = (this["image"] as? JsonObject)?.let {
    it.field("medium").takeIf(tvPoster::matches) ?: it.field("original").takeIf(tvOriginal::matches)
}

private val tvShowId = Regex("[1-9][0-9]{0,17}")

private suspend fun tvMazeShow(http: MetadataHttp, id: String): JsonObject? {
    require(tvShowId.matches(id))
    val show = tvGate.get(http, "https://api.tvmaze.com/shows/$id", emptyMap()) as? JsonObject
    return show?.takeIf { it.field("id") == id }
}

internal suspend fun tvMazePoster(http: MetadataHttp, id: String) = tvMazeShow(http, id)?.showPoster()

internal suspend fun loadTvMazeDetails(http: MetadataHttp, id: String) =
    checkNotNull(tvMazeShow(http, id)?.showCandidate())

private fun JsonObject.showCandidate(): MetadataCandidate? {
    val key = field("id").takeIf(tvShowId::matches) ?: return null
    val title = field("name").plain()
    if (title.isEmpty()) return null
    val summary = listOf(field("premiered"), field("summary"))
        .map { it.plain() }.filter { it.isNotEmpty() }.joinToString(" · ")
    // The show's original audio language does not identify the language of its summary.
    return MetadataCandidate(ProviderId.TVMAZE, key, title, summary, "und", "https://www.tvmaze.com/shows/$key", showPoster())
}

internal class TvMazeProvider(private val http: MetadataHttp) : MetadataProvider {
    override val id = ProviderId.TVMAZE

    override suspend fun search(kind: MediaKind, query: String, language: String): List<MetadataCandidate> {
        val term = query.trim()
        if (kind != MediaKind.SERIES || term.isEmpty()) return emptyList()
        val response = tvGate.get(http, "https://api.tvmaze.com/search/shows", mapOf("q" to term))
        return response.results().mapNotNull { (it["show"] as? JsonObject)?.showCandidate() }.limited()
    }
}

private val mbidPattern = Regex("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}")

internal class MusicBrainzProvider(private val http: MetadataHttp) : MetadataProvider {
    override val id = ProviderId.MUSICBRAINZ

    override suspend fun search(kind: MediaKind, query: String, language: String) =
        suggestions(kind, query, language).map { it.candidate }

    override suspend fun suggestions(kind: MediaKind, query: String, language: String): List<EntrySuggestion> {
        val term = query.trim()
        if (kind != MediaKind.MUSIC || term.isEmpty()) return emptyList()
        // Quoting a Lucene phrase prevents a title from introducing other field selectors.
        val phrase = term.replace("\\", "\\\\").replace("\"", "\\\"")
        val response = musicGate.get(
            http, "https://musicbrainz.org/ws/2/recording",
            mapOf("query" to "recording:\"$phrase\"", "fmt" to "json", "limit" to RESULT_LIMIT.toString()),
        )
        return response.results("recordings").mapNotNull(::recordingSuggestion)
            .distinctBy { it.candidate.externalId }.take(RESULT_LIMIT).toList()
    }
}

internal suspend fun lookupRecording(http: MetadataHttp, id: String): EntrySuggestion {
    require(mbidPattern.matches(id))
    val row = musicGate.get(http, "https://musicbrainz.org/ws/2/recording/$id",
        mapOf("inc" to "artist-credits", "fmt" to "json")) as JsonObject
    return checkNotNull(recordingSuggestion(row)).also { require(it.candidate.externalId == id) }
}

private fun recordingSuggestion(row: JsonObject): EntrySuggestion? {
    val key = row.field("id").lowercase().takeIf(mbidPattern::matches) ?: return null
    val title = row.field("title").plain()
    if (title.isEmpty()) return null
    val credit = row.artistCredit()
    val summary = listOf(credit, row.field("first-release-date"), row.field("disambiguation"))
        .map { it.plain() }.filter { it.isNotEmpty() }.joinToString(" · ")
    val primary = ((row["artist-credit"] as? JsonArray)?.firstOrNull() as? JsonObject)?.let {
        it.textField("name").ifBlank { (it["artist"] as? JsonObject)?.textField("name").orEmpty() }
    }.orEmpty().plain()
    return EntrySuggestion(MetadataCandidate(ProviderId.MUSICBRAINZ, key, title, summary, "und", "https://musicbrainz.org/recording/$key"),
        artist = primary)
}

private val gamesGate = RequestGate(300)
private val gameLink = Regex("https://www[.]freetogame[.]com/[a-zA-Z0-9_-]+")

internal class FreeToGameProvider(private val http: MetadataHttp) : MetadataProvider {
    override val id = ProviderId.FREETOGAME

    override suspend fun search(kind: MediaKind, query: String, language: String) =
        suggestions(kind, query, language).map { it.candidate }

    override suspend fun suggestions(kind: MediaKind, query: String, language: String): List<EntrySuggestion> {
        val term = query.trim()
        if (kind != MediaKind.GAME || term.isEmpty()) return emptyList()
        // The public API supplies a bounded catalog rather than a title search. Never send the local title.
        val catalog = gamesGate.get(http, "https://www.freetogame.com/api/games", emptyMap())
        return catalog.results().mapNotNull { game ->
            val key = game.field("id").toLongOrNull()?.takeIf { it > 0 }?.toString() ?: return@mapNotNull null
            val title = game.field("title").plain()
            if (!title.contains(term, ignoreCase = true)) return@mapNotNull null
            val source = game.field("freetogame_profile_url").takeIf(gameLink::matches) ?: return@mapNotNull null
            val summary = listOf("release_date", "platform", "genre", "developer", "publisher", "short_description")
                .map { game.field(it).plain() }.filter(String::isNotBlank).distinct().joinToString(" · ")
            val cover = game.field("thumbnail").takeIf { it == "https://www.freetogame.com/g/$key/thumbnail.jpg" }
            fun field(name: String) = listOfNotNull(game.field(name).plain().takeIf(String::isNotBlank))
            EntrySuggestion(MetadataCandidate(id, key, title, summary, "en", source, cover), facts = WikiFacts(
                developers = field("developer"), publishers = field("publisher"), genres = field("genre"),
                platforms = field("platform"),
                dates = listOfNotNull(runCatching { LocalDate.parse(game.field("release_date")) }.getOrNull()),
            ))
        }.sortedByDescending { it.candidate.title.equals(term, true) }.distinctBy { it.candidate.externalId }.take(RESULT_LIMIT).toList()
    }
}

private fun JsonObject.textField(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()

private fun JsonObject.artistCredit() =
    (this["artist-credit"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().joinToString("") { entry ->
        val artist = entry["artist"] as? JsonObject
        entry.textField("name").ifBlank { artist?.textField("name").orEmpty() } + entry.textField("joinphrase")
    }.plain()

internal suspend fun recordingReleases(http: MetadataHttp, recording: String, offset: Int): ReleasePage {
    require(mbidPattern.matches(recording) && offset in 0..10000)
    val response = musicGate.get(http, "https://musicbrainz.org/ws/2/release",
        mapOf("recording" to recording, "fmt" to "json", "limit" to "25",
            "inc" to "artist-credits", "offset" to offset.toString())) as JsonObject
    check(response.field("release-offset").toIntOrNull() == offset)
    val count = checkNotNull(response.field("release-count").toIntOrNull())
    val rows = response["releases"] as JsonArray
    check(count >= 0 && rows.size <= 25)
    val results = rows.filterIsInstance<JsonObject>().mapNotNull { row ->
        val id = row.field("id").lowercase().takeIf(mbidPattern::matches) ?: return@mapNotNull null
        val title = row.textField("title").plain()
        val artist = row.artistCredit()
        if (!validReleaseLabel(title) || !validReleaseLabel(artist)) return@mapNotNull null
        val edition = listOf("date", "country", "disambiguation")
            .map { row.textField(it).plain() }.filter(String::isNotBlank).joinToString(" · ")
        RecordingRelease(id, title, artist, edition)
    }.distinctBy { it.id }
    return ReleasePage(results, (offset + rows.size).takeIf { it > offset && it < count && it <= 10000 })
}

// Only use the exact recording's numeric position. Printed numbers may include letters or side labels.
internal suspend fun recordingPositions(http: MetadataHttp, recording: String, release: String): List<TrackLocation> {
    require(mbidPattern.matches(recording) && mbidPattern.matches(release))
    val response = musicGate.get(http, "https://musicbrainz.org/ws/2/release/$release",
        mapOf("inc" to "recordings", "fmt" to "json")) as JsonObject
    check(response.field("id") == release)
    return buildList {
        for (medium in response.results("media")) {
            val disc = medium.field("position").toIntOrNull()?.takeIf { it > 0 } ?: continue
            for (item in (medium["tracks"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()) {
                if ((item["recording"] as? JsonObject)?.field("id") != recording) continue
                val track = item.field("position").toIntOrNull()?.takeIf { it > 0 } ?: continue
                add(TrackLocation(disc, track))
            }
        }
    }.distinct()
}

internal suspend fun availableReleases(http: MetadataHttp, recording: String): List<ReleaseCover> {
    require(mbidPattern.matches(recording))
    val response = musicGate.get(
        http, "https://musicbrainz.org/ws/2/release",
        mapOf("recording" to recording, "fmt" to "json", "limit" to "25"),
    )
    return response.results("releases").mapNotNull { row ->
        val id = row.field("id").lowercase().takeIf(mbidPattern::matches) ?: return@mapNotNull null
        val artwork = row["cover-art-archive"] as? JsonObject ?: return@mapNotNull null
        if (artwork["front"] != JsonPrimitive(true) || artwork["darkened"] == JsonPrimitive(true)) return@mapNotNull null
        val title = row.field("title").plain().ifBlank { return@mapNotNull null }
        val details = listOf("date", "country", "disambiguation")
            .map { row.field(it).plain() }.filter(String::isNotBlank).joinToString(" · ")
        ReleaseCover(id, title, details)
    }.distinctBy { it.releaseId }.take(RESULT_LIMIT).toList()
}

internal fun archiveReleaseId(url: String): String {
    val id = url.removePrefix("https://coverartarchive.org/release/").removeSuffix("/front-500")
    require(mbidPattern.matches(id) && url == "https://coverartarchive.org/release/$id/front-500")
    return id
}

internal val tmdbGate = RequestGate(150)

internal suspend fun tmdbResults(
    transport: ProviderTransport, kind: MediaKind, query: String, language: String, readToken: String,
): List<ScreenPreview> {
    require(query.length in 1..256)
    val tv = kind == MediaKind.SERIES
    val locale = if (language.startsWith("zh", ignoreCase = true)) "zh-CN" else "en-US"
    val response = tmdbGate.read {
        transport.tmdb(kind, mapOf("query" to query, "language" to locale, "include_adult" to "false"), readToken)
    }
    return response.results("results").mapNotNull { row ->
        val id = row.field("id").toLongOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
        val title = row.field(if (tv) "name" else "title").plain().ifBlank { return@mapNotNull null }
        ScreenPreview(
            title, row.field(if (tv) "first_air_date" else "release_date").plain(),
            row.field("overview").plain(), "https://www.themoviedb.org/${if (tv) "tv" else "movie"}/$id",
        )
    }.distinctBy { it.sourceUrl }.take(RESULT_LIMIT).toList()
}

internal suspend fun wikiEntities(
    http: MetadataHttp, ids: List<String>, props: String, languages: List<String>,
): JsonObject {
    require(ids.size in 1..50 && ids.all(itemId::matches))
    val response = wikiGate.get(
        http, "https://www.wikidata.org/w/api.php",
        mapOf(
            "action" to "wbgetentities", "format" to "json", "ids" to ids.joinToString("|"),
            "props" to props, "languages" to languages.joinToString("|"),
        ) + if ("zh-hans" in languages && "labels" in props) mapOf("languagefallback" to "1") else emptyMap(),
    )
    return (response as? JsonObject)?.get("entities") as? JsonObject ?: error("Invalid entity response")
}
