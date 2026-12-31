package app.momently.data

import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.fromHttpToGmtDate
import kotlin.time.Clock

internal fun artworkNow() = Clock.System.now().toEpochMilliseconds()
internal const val MAX_CACHE_MILLIS = 7L * 24 * 60 * 60 * 1000

internal class DownloadedImage(val bytes: ByteArray, val expiresAt: Long)

// This client has no conditional revalidation or untransformed-only display path.
// Decline responses requiring either, even when offline storage was requested.
internal fun imageExpiry(headers: Headers, now: Long = artworkNow(), retainOffline: Boolean = false): Long {
    val directives = headers.getAll(HttpHeaders.CacheControl).orEmpty()
        .flatMap { it.split(',') }.map { it.trim().lowercase() }
    fun String.name() = substringBefore('=').trim()
    require(directives.none { it.name() in setOf("no-store", "no-cache", "no-transform") })
    if (retainOffline) require(directives.none { it.name() == "must-revalidate" })
    val ages = directives.filter { it.name() == "max-age" }
    require(ages.size <= 1)
    fun seconds(input: String): Long {
        require(input.isNotEmpty() && input.all { it in '0'..'9' })
        return input.toLong().coerceAtMost(Int.MAX_VALUE.toLong())
    }
    val age = headers[HttpHeaders.Age]?.let(::seconds) ?: 0L
    val date = headers[HttpHeaders.Date]?.fromHttpToGmtDate()?.timestamp ?: now
    val base = minOf(now - age * 1000, date)
    val deadline = when {
        ages.isNotEmpty() -> base + 1000 * seconds(ages.single().substringAfter('=', "").trim().removeSurrounding("\""))
        headers[HttpHeaders.Expires] != null -> {
            val expires = checkNotNull(headers[HttpHeaders.Expires]).fromHttpToGmtDate().timestamp
            minOf(expires, base + (expires - date))
        }
        else -> now + MAX_CACHE_MILLIS
    }
    require(deadline > now)
    return minOf(now + MAX_CACHE_MILLIS, deadline)
}
