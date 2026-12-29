package app.momently.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WatchedDirectionTest {
    @Test
    fun onlyPromotesAnExplicitUnwatchedState() {
        val states = listOf(true, false, null)
        for (local in states) for (remote in states) {
            val direction = watchedDirection(local, remote, 0)
            if (local == remote || local == null || remote == null) assertNull(direction)
            else assertEquals(if (local) SyncDirection.PUSH else SyncDirection.PULL, direction)
        }
    }

    @Test
    fun onlyRemoteWritesRequireZeroPosition() {
        for (position in listOf(null, -1L, 1L, Long.MAX_VALUE)) {
            assertNull(watchedDirection(true, false, position))
            assertEquals(SyncDirection.PULL, watchedDirection(false, true, position))
        }
    }
}
