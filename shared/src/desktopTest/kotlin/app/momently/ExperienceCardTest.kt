package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.momently.media.MediaKind
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class ExperienceCardTest {
    @Test fun compactCardsKeepActionsReachableAndHistoryIndependent() = runComposeUiTest {
        var selected by mutableStateOf(MediaKind.MOVIE)
        var count by mutableStateOf(0)
        setContent {
            MomentlyTheme {
                Column(Modifier.width(220.dp)) {
                    var expanded by remember(selected) { mutableStateOf(true) }
                    ExperienceCard(selected, count, if (count == 0) null else LocalDate(2025, 3, 2), "action") { count++ }
                    ExperienceHistory(selected, count, "history", expanded) { expanded = !expanded }
                }
            }
        }
        for (kind in MediaKind.entries) {
            runOnIdle { selected = kind; count = 0 }
            onNodeWithTag("history").assertHasNoClickAction().assertTextContains("0")
            onNodeWithTag("action").assertIsDisplayed().performClick().performClick()
            onNodeWithTag("history").assertTextContains("2").performClick()
            onNodeWithTag("action").assertIsDisplayed()
            runOnIdle { assertEquals(2, count) }
        }
    }
}
