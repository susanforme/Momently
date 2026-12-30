package app.momently

import app.momently.media.*
import kotlinx.datetime.*

internal data class IsoWeek(val year: Int, val number: Int) {
    val label get() = "$year-W" + number.toString().padStart(2, '0')
    val monday: LocalDate get() {
        val jan4 = LocalDate(year, 1, 4)
        return jan4.plus((number - 1) * 7 - jan4.dayOfWeek.ordinal, DateTimeUnit.DAY)
    }
}

internal fun LocalDate.isoWeek(): IsoWeek {
    // The Thursday of a week always belongs to that week's ISO year.
    val thursday = plus(3 - dayOfWeek.ordinal, DateTimeUnit.DAY)
    return IsoWeek(thursday.year, (thursday.dayOfYear - 1) / 7 + 1)
}

internal data class ActivityPeriod(
    val year: Int? = null,
    val month: Int? = null,
    val undated: Boolean = false,
    val week: IsoWeek? = null,
) {
    fun includes(day: LocalDate?): Boolean = when {
        undated -> day == null
        week != null -> day?.isoWeek() == week
        year == null -> true
        else -> day != null && day.year == year && (month == null || day.month.ordinal + 1 == month)
    }
}

internal data class ActivityFilter(val work: MediaRef? = null, val platform: String? = null) {
    fun includes(event: ActivityEntry) =
        (work == null || event.work == work) && (platform == null || event.platform == platform)
}

/** Resolve one logged experience from the same unexpired snapshot used by the dashboard. */
internal fun ActivityEntry.durationMinutes(runtimes: Map<MediaRef, Int>): Long? = when (hit.kind) {
    MediaKind.GAME -> minutes
    MediaKind.MOVIE -> runtime?.takeIf { it > 0 } ?: runtimes[ref]
    MediaKind.SERIES -> runtimes[ref]
    MediaKind.MUSIC -> null
}?.takeIf { it > 0 }?.toLong()

internal data class ActivityTotals(
    val films: Int, val screenings: Int, val episodes: Int, val rewatches: Int,
    val albums: Int, val albumPlays: Int, val songs: Int, val songPlays: Int,
)

internal data class PlatformTime(
    val platform: String,
    val minutes: Long,
    val prior: Long,
    val lifetime: Long?,
)

internal data class PlatformBaseline(
    val work: MediaRef, val platform: String, val prior: Long = 0, val lifetime: Long? = null,
)

internal data class ActivityLedger(val groups: List<ActivityDay>, val baselines: List<PlatformBaseline>)

/** Only explicitly related platform / edition records share a work identity. */
internal fun gameWorkIds(ids: Set<String>, relations: List<GameRelation>): Map<String, String> {
    val parent = ids.associateWith { it }.toMutableMap()
    fun root(id: String): String {
        var current = id
        while (parent.getValue(current) != current) {
            parent[current] = parent.getValue(parent.getValue(current))
            current = parent.getValue(current)
        }
        return current
    }
    for (relation in relations) {
        if (relation.type != GameRelationType.OTHER_PLATFORM && relation.type != GameRelationType.EDITION_OF) continue
        if (relation.sourceId !in ids || relation.targetId !in ids) continue
        val a = root(relation.sourceId)
        val b = root(relation.targetId)
        if (a != b) parent[maxOf(a, b)] = minOf(a, b)
    }
    return ids.associateWith(::root)
}

internal data class GameLedger(val entries: List<ActivityEntry>, val baselines: List<PlatformBaseline>)

internal fun gameLedger(games: List<Game>, links: List<GameRelation>, sources: List<PlatformActivity>): GameLedger {
    val works = gameWorkIds(games.mapTo(mutableSetOf()) { it.id }, links)
    val byGame = sources.groupBy { it.gameId }
    val baselines = mutableListOf<PlatformBaseline>()
    val entries = buildList {
        for (game in games) {
            val work = MediaRef(MediaKind.GAME, works.getValue(game.id))
            val details = game.details
            fun hit(platform: String): MediaHit {
                val detail = listOf(platform, details.edition).filter(String::isNotBlank).joinToString(" · ")
                return MediaHit(MediaKind.GAME, game.id, details.title, detail, details.rating, details.favorite)
            }
            if (details.priorMinutes > 0) baselines.add(PlatformBaseline(work, details.platform, details.priorMinutes.toLong()))
            for (session in game.sessions) {
                add(ActivityEntry(session.id, session.date, hit(details.platform), session.minutes, session.note,
                    work = work, platform = details.platform))
            }
            for (source in byGame[game.id].orEmpty()) {
                if (source.lifetimeMinutes != null) baselines.add(PlatformBaseline(work, source.platform, lifetime = source.lifetimeMinutes))
                for (slice in source.intervals) {
                    add(ActivityEntry(slice.id, slice.date, hit(source.platform), slice.minutes,
                        work = work, platform = source.platform, external = true))
                }
            }
        }
    }
    return GameLedger(entries, baselines)
}
