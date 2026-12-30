package app.momently.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ScreenshotDraftTest {
    @Test
    fun preservesUnknownDatesAndThePrecisionChosenByTheUser() {
        val draft = ScreenshotDraft("game", "截图.jpg")
        assertEquals("UNKNOWN", draft.precision)
        assertEquals("DAY", draft.copy(capturedAt = "2024-02-29").precision)
        assertEquals("MINUTE", draft.copy(capturedAt = "2024-02-29T13:01").precision)
        assertEquals("SECOND", draft.copy(capturedAt = "2024-02-29T13:01:02").precision)
        assertEquals("FRACTION", draft.copy(capturedAt = "2024-02-29T13:01:02.123").precision)
        for (invalid in listOf("0000-01-01", "2025-02-29", "2024-01/01", "2024-12-31T25:00")) {
            assertFailsWith<IllegalArgumentException> { draft.copy(capturedAt = invalid) }
        }
    }

    @Test
    fun rejectsPathsAndProviderUrisInOriginalNamesOrSources() {
        for (invalid in listOf("..", "../file.jpg", "a\\b.png", "D:file.png", "file\u0000name.png", "https://host/")) {
            assertFailsWith<IllegalArgumentException> { ScreenshotDraft("game", invalid) }
        }
        assertFailsWith<IllegalArgumentException> { ScreenshotDraft("game", "a.png", source = "content://handle") }
    }
}
