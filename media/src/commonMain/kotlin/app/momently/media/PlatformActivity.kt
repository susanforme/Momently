package app.momently.media

import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDate

/** Optional game library contract. Provide only confirmed, non-overlapping intervals.
 * Split multi-day intervals into dated slices with unique IDs in the journal time zone.
 * A lifetime counter is never a substitute for a dated interval.
 */
interface PlatformActivitySource {
    val platformActivity: Flow<List<PlatformActivity>>
}

data class PlatformActivity(
    val gameId: String,
    val platform: String,
    val intervals: List<PlatformInterval>,
    val lifetimeMinutes: Long? = null,
) {
    init { require(lifetimeMinutes == null || lifetimeMinutes >= 0) }
}

data class PlatformInterval(val id: String, val date: LocalDate?, val minutes: Int) {
    init { require(id.isNotBlank() && minutes > 0) }
}
