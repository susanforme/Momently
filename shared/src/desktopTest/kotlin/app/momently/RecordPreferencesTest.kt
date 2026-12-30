package app.momently

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlin.test.*
import kotlin.time.Clock

@OptIn(ExperimentalTestApi::class)
class RecordPreferencesTest {
    private class Store : AppearanceStore {
        private val values = mutableMapOf<String, String>()
        override fun read(key: String) = values[key]
        override fun write(key: String, value: String) { values[key] = value }
    }

    @Test
    fun quarterStarsKeepAllTwentyOnePersonalRatingsDistinct() {
        val stars = RatingScale.Stars
        assertEquals("0 / 5", stars.label(0))
        assertEquals("3.75 / 5", stars.label(15))
        assertEquals("5.0 / 5", stars.label(20, decimal = true))
        assertEquals(21, (0..20).map { stars.number(it) }.distinct().size)
        assertEquals("7.5 / 10", RatingScale.Points.label(15))
        assertEquals(15, parseRating("7.5"))
    }

    @Test
    fun displayChangesApplyWithoutReopeningAndSurviveRestart() = runDesktopComposeUiTest(760, 540) {
        val store = Store()
        val state = AppearanceState(store)
        val today = Clock.System.todayIn(TimeZone.currentSystemDefault())
        val compact = mutableStateOf(false)
        setContent {
            CompositionLocalProvider(LocalAppearance provides state, LocalShellCompact provides compact.value) {
                MomentlyTheme {
                    Column {
                        RecordPreferences(true)
                        Text(CollectionDate(today), Modifier.testTag("exampleDate"))
                        Row { CollectionScore(15) }
                        if (allowTitleMarquee) Text("Marquee", Modifier.testTag("motionEnabled"))
                    }
                }
            }
        }
        onNodeWithTag("relativeTime").assertIsOn().performClick().assertIsOff()
        onNodeWithTag("exampleDate").assertTextContains(today.year.toString(), substring = true)
        onNodeWithTag("ratingTenPoints").assertIsSelected()
        onNodeWithText("7.5").assertExists()
        onNodeWithTag("ratingFiveStars").performClick().assertIsSelected()
        onNodeWithText("3.75").assertExists()
        onNodeWithText("/5").assertExists()
        onNodeWithTag("titleMarquee").assertIsOn().performClick().assertIsOff()
        onNodeWithTag("motionEnabled").assertDoesNotExist()
        val restored = AppearanceState(store).records
        assertFalse(restored.relative)
        assertFalse(restored.marquee)
        assertEquals(RatingScale.Stars, restored.scale)
        runOnIdle { compact.value = true }
        onNodeWithTag("titleMarquee").assertDoesNotExist()
        onNodeWithTag("ratingFiveStars").assertIsSelected()
    }

    @Test
    fun failedWritesStayLocalAndAreNotHiddenByOtherSuccessfulWrites() {
        val state = RecordDisplay(object : AppearanceStore {
            override fun read(key: String): String? = null
            override fun write(key: String, value: String) {
                if (key == "records.marquee" && value == "false") error("read-only")
            }
        })
        state.changeMarquee(false)
        state.changeScale(RatingScale.Stars)
        assertFalse(state.marquee)
        assertTrue(state.temporary)
        state.changeMarquee(true)
        assertFalse(state.temporary)
    }
}
