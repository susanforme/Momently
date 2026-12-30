package app.momently

import androidx.compose.runtime.staticCompositionLocalOf
import app.momently.media.VaultSchedule

/** Notify the mobile OS scheduler after reading a saved, user-confirmed backup schedule. */
val LocalVaultSchedule = staticCompositionLocalOf<(VaultSchedule) -> Unit> { {} }

/** The vault rechecks the actual due time when the OS wakes us. Never persist its credentials here. */
fun VaultSchedule.nextBackupAt(now: Long): Long? {
    if (hours <= 0) return null
    val interval = hours * 3_600_000L
    val elapsed = lastMillis?.let { now - it }
    if (elapsed != null && elapsed in 0 until interval) return now + (interval - elapsed)
    // The journal applies a 15-minute failure backoff; the OS may run later.
    return if (failed) now + 900_000L else now
}
