package app.momently

import app.momently.media.VaultChanged
import app.momently.media.VaultReview
import app.momently.media.WorkIdentityConflict
import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class VaultWatchTest {
    @Test
    fun conflictingIdentifiersInvalidatePendingChoicesInsteadOfRetryingOffline() = runTest {
        var expired = false
        watchVaultReview({ throw WorkIdentityConflict() }, { error("Online") }) {
            assertNull(it)
            expired = true
        }
        assertTrue(expired)
    }

    @Test
    fun checksImmediatelyThenBacksOffUntilRecoveryAndStopsAtANewRevision() = runTest {
        val times = mutableListOf<Long>()
        val messages = mutableListOf<Boolean>()
        val next = VaultReview(0, 1, emptyList()) { error("Never confirm automatically") }
        val replacements = mutableListOf<VaultReview?>()
        watchVaultReview({
            times += testScheduler.currentTime
            when (times.size) {
                in 1..6 -> error("offline")
                7 -> null
                else -> next
            }
        }, { messages.add(it) }, { replacements.add(it) })
        assertEquals(listOf(60_000L, 120_000L, 240_000L, 480_000L, 900_000L, 900_000L, 30_000L),
            times.zipWithNext { a, b -> b - a })
        assertEquals(List(6) { true } + listOf(false, false), messages)
        assertSame(next, replacements.single())
    }

    @Test
    fun cancellationDropsLateChecksAndAnInvalidDestinationEndsTheReview() = runTest {
        var checks = 0
        var expired = false
        val job = launch {
            watchVaultReview({
                checks++
                delay(5_000)
                null
            }, { error("Unexpected result") }, { error("Cancelled") })
        }
        runCurrent()
        job.cancelAndJoin()
        advanceTimeBy(900_000)
        assertEquals(1, checks)
        watchVaultReview({ throw VaultChanged() }, { error("Stale destination") }) {
            assertNull(it)
            expired = true
        }
        assertTrue(expired)
    }
}
