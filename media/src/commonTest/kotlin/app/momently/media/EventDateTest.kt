package app.momently.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate

class EventDateTest {
    @Test
    fun acceptsPositiveYearsThroughToday() {
        val today = LocalDate(2024, 2, 29)
        assertTrue(isValidEventDate(LocalDate(1, 1, 1), today))
        assertTrue(isValidEventDate(today, today))
        assertFalse(isValidEventDate(LocalDate(0, 12, 31), today))
        assertFalse(isValidEventDate(LocalDate(2024, 3, 1), today))
    }

    @Test
    fun unknownWatchDateIsDistinctFromAnInvalidDate() {
        assertNull(WatchDraft(null).date)
        val firstDay = LocalDate(1, 1, 1)
        assertEquals(firstDay, WatchDraft(firstDay).date)
        assertFailsWith<IllegalArgumentException> { WatchDraft(LocalDate(0, 1, 1)) }
        assertFailsWith<IllegalArgumentException> { WatchDraft(LocalDate(9999, 12, 31)) }
    }
}
