package app.momently.data

import app.momently.db.MomentlyDatabase
import app.momently.media.*
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.*
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.uuid.Uuid

private data class CompletedEvent(val id: String, val item: String, val kind: MediaKind, val completed: Instant)
private data class BoundEvent(val source: CompletedEvent, val local: LocalMatch, val event: ServerEvent)
private class ReviewedEvents(val profile: ServerProfile, val records: List<BoundEvent>, skipped: Int) :
    HistoryPreview(records.map { it.event }, skipped)

private fun invalid(): Nothing = throw ServerFailure(ServerError.RESPONSE)
private fun outdated(): Nothing = throw ServerFailure(ServerError.STALE)
private fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
private val eventKey = Regex("[A-Za-z0-9][A-Za-z0-9_.:-]{0,127}")

private fun JsonObject.readEvent(id: String): CompletedEvent? {
    val item = string("itemId")?.takeIf(eventKey::matches) ?: return null
    val kind = when (string("type")) {
        "Movie" -> MediaKind.MOVIE
        "Episode" -> MediaKind.SERIES
        "Audio" -> MediaKind.MUSIC
        else -> return null
    }
    val value = string("completedAt")?.takeIf { it.length in 20..40 } ?: return null
    val completed = try { Instant.parse(value) } catch (_: IllegalArgumentException) { return null }
    if (completed > Clock.System.now()) return null
    return CompletedEvent(id, item, kind, completed)
}

private fun MomentlyDatabase.resolveEvent(profile: ServerProfile, record: CompletedEvent): BoundEvent? {
    val queries = serverHistoryQueries
    if (queries.recordedEvent(profile.id, record.id).executeAsOne()) return null
    val target = when (record.kind) {
        MediaKind.MOVIE -> queries.historyMovie(profile.id, record.item) { id, title ->
            LocalMatch(id, title)
        }
        MediaKind.SERIES -> queries.historyEpisode(profile.id, record.item) { id, title, season, episode ->
            LocalMatch(id, "$title · S${season}E$episode")
        }
        MediaKind.MUSIC -> queries.historyTrack(profile.id, record.item) { id, title, artist ->
            LocalMatch(id, "$title · $artist")
        }
        MediaKind.GAME -> return null
    }.executeAsList().singleOrNull() ?: return null
    val date = record.completed.toLocalDateTime(TimeZone.currentSystemDefault()).date
    if (!isValidEventDate(date)) return null
    return BoundEvent(record, target, ServerEvent(record.id, record.kind, target.title, date))
}

internal fun MomentlyDatabase.reviewHistory(profile: ServerProfile, document: String): HistoryPreview {
    if (document.length > 2097152 || document.encodeToByteArray().size > 2097152) invalid()
    val data = try {
        Json.parseToJsonElement(document) as? JsonObject ?: invalid()
    } catch (_: IllegalArgumentException) {
        invalid()
    }
    if (data.string("serverId") != profile.serverId || data.string("userId") != profile.userId ||
        data.string("service") != profile.kind.name
    ) invalid()
    val rows = data["events"] as? JsonArray ?: invalid()
    if (rows.size !in 1..2000) invalid()
    val eligible = rows.filterIsInstance<JsonObject>().groupBy { it.string("eventId") }.mapNotNull { (key, group) ->
        val id = key?.takeIf(eventKey::matches) ?: return@mapNotNull null
        val record = group.distinct().singleOrNull()?.readEvent(id) ?: return@mapNotNull null
        resolveEvent(profile, record)
    }
    return ReviewedEvents(profile, eligible, rows.size - eligible.size)
}

internal fun MomentlyDatabase.writeHistory(profile: ServerProfile, review: HistoryPreview, ids: Set<String>): Int {
    if (review !is ReviewedEvents || review.profile != profile || ids.isEmpty()) outdated()
    val selected = review.records.filter { it.event.id in ids }
    if (selected.size != ids.size) outdated()
    for (row in selected) {
        if (resolveEvent(profile, row.source) != row) outdated()
        val id = Uuid.random().toString()
        val target = row.local.id
        val date = row.event.date.toString()
        when (row.event.kind) {
            MediaKind.MOVIE -> libraryQueries.insertWatch(id, target, date, "")
            MediaKind.SERIES -> seriesQueries.recordViewing(id, target, date, "")
            MediaKind.MUSIC -> musicQueries.insertListen(id, target, date, "")
            MediaKind.GAME -> invalid()
        }
        serverHistoryQueries.saveEvent(profile.id, row.event.id)
    }
    return selected.size
}
