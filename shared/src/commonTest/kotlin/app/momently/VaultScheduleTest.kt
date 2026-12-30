package app.momently

import app.momently.media.VaultSchedule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class VaultScheduleTest {
    @Test
    fun disabledBackupsHaveNoWakeupAndReopeningDoesNotPostponeDueWork() {
        val hour = 3_600_000L
        val last = 10 * hour
        assertNull(VaultSchedule().nextBackupAt(last))
        val plan = VaultSchedule(6, last)
        assertEquals(last + 6 * hour, plan.nextBackupAt(last))
        assertEquals(last + 6 * hour, plan.nextBackupAt(last + 5 * hour))
        assertEquals(last + 8 * hour, plan.nextBackupAt(last + 8 * hour))
        assertEquals(last, plan.copy(lastMillis = null).nextBackupAt(last))
        assertEquals(last - hour, plan.nextBackupAt(last - hour))
        assertEquals(last + 8 * hour + 900_000L, plan.copy(failed = true).nextBackupAt(last + 8 * hour))
    }
}
