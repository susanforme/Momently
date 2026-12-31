package app.momently.data

import kotlinx.serialization.Serializable

@Serializable
enum class PlatformSource { STEAM, PSN, SWITCH, GOG, EPIC }

@Serializable
data class PlatformAward(
    val code: String,
    val name: String,
    val unlocked: Boolean,
    val unlockedAt: Long? = null,
    val description: String = "",
    val hidden: Boolean = false,
    val progress: Long? = null,
    val target: Long? = null,
    val tier: String = "",
)

/** A read-only observation. Time fields use epoch seconds, duration uses minutes. */
@Serializable
data class PlatformSnapshot(
    val platform: PlatformSource,
    val origin: String,
    val accountId: String,
    val externalId: String,
    val title: String,
    val awards: List<PlatformAward> = emptyList(),
    val complete: Boolean = false,
    val minutes: Long? = null,
    val firstPlayedAt: Long? = null,
    val days: Map<String, Long> = emptyMap(),
    val holdingId: String? = null,
)

val PlatformSource.label: String get() = when (this) {
    PlatformSource.STEAM -> "Steam"
    PlatformSource.PSN -> "PlayStation"
    PlatformSource.SWITCH -> "Nintendo Switch"
    PlatformSource.GOG -> "GOG"
    PlatformSource.EPIC -> "Epic Games"
}

internal fun PlatformSnapshot.validate() {
    fun String.id(max: Int) = length in 1..max && isNotBlank() && none(Char::isISOControl)
    require(origin.id(96) && accountId.id(256) && externalId.id(512) && title.id(1024))
    require(holdingId?.id(321) != false)
    require(awards.size <= 10_000 && awards.map { it.code }.toSet().size == awards.size)
    require(awards.isNotEmpty() || minutes != null || days.isNotEmpty())
    if (platform == PlatformSource.STEAM) {
        require(accountId.matches(Regex("[1-9][0-9]{16}")) && holdingId == externalId)
        require(externalId.toUIntOrNull()?.takeIf { it > 0u }?.toString() == externalId)
    }
    require(minutes == null || minutes in 0..UInt.MAX_VALUE.toLong())
    require(firstPlayedAt == null || firstPlayedAt in 1..253402300799L)
    require(days.size <= 20_000)
    days.forEach { (day, value) ->
        require(day.length == 10 && kotlinx.datetime.LocalDate.parse(day).year in 1..9999 && value in 0..1440)
    }
    for (row in awards) {
        require(row.code.id(512) && row.name.id(1024) && row.description.length <= 8192 && row.tier.length <= 96)
        require(row.unlockedAt == null || row.unlocked && row.unlockedAt in 1..253402300799L)
        require(row.progress == null || row.progress >= 0)
        require(row.target == null || row.target > 0)
    }
}

val PlatformSnapshot.totalMinutes: Long? get() =
    listOfNotNull(minutes, days.values.takeIf { it.isNotEmpty() }?.sum()).maxOrNull()

internal fun PlatformSnapshot.mergePrior(previous: PlatformSnapshot?): PlatformSnapshot {
    if (previous == null) return copy(awards = awards.sortedBy { it.code })
    val old = previous.awards.associateBy { it.code }
    val merged = old.toMutableMap()
    for (next in awards) {
        val prior = old[next.code]
        merged[next.code] = if (prior == null) next else next.copy(
            unlocked = prior.unlocked || next.unlocked,
            unlockedAt = prior.unlockedAt ?: next.unlockedAt,
            name = if (next.name == next.code) prior.name else next.name,
            description = next.description.ifBlank { prior.description },
            tier = next.tier.ifBlank { prior.tier },
            progress = next.progress ?: prior.progress, target = next.target ?: prior.target,
        )
    }
    return copy(
        awards = merged.values.sortedBy { it.code },
        complete = (complete && merged.size == awards.size) || (previous.complete && merged.size == old.size),
        minutes = listOfNotNull(previous.minutes, minutes).maxOrNull(),
        days = previous.days + days,
        firstPlayedAt = listOfNotNull(previous.firstPlayedAt, firstPlayedAt).minOrNull(),
    )
}

data class ClientScan(val snapshots: List<PlatformSnapshot>, val incomplete: Boolean = false)
