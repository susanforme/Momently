package app.momently

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.*
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class StitchSelectTest {
    @Test
    fun toolbarMenuFlipsAtTheTrailingAndBottomEdges() {
        val position = SelectPosition(gap = 8)
        val window = IntSize(800, 600)
        val menu = IntSize(192, 240)
        assertEquals(IntOffset(584, 252), position.calculatePosition(
            IntRect(700, 500, 776, 532), window, LayoutDirection.Ltr, menu))
        assertEquals(IntOffset(24, 100), position.calculatePosition(
            IntRect(24, 60, 100, 92), window, LayoutDirection.Rtl, menu))
    }

    @Test
    fun settingsFieldKeepsTheMenuAtTheTrailingEdge() = runComposeUiTest {
        val position = SelectPosition(gap = 6, alignEnd = true)
        assertEquals(IntOffset(340, 106), position.calculatePosition(
            IntRect(400, 64, 548, 100), IntSize(960, 600), LayoutDirection.Ltr, IntSize(208, 124)))
        setContent {
            MomentlyTheme {
                StitchSelect("English", "language", listOf(SelectOption("English", "en", true)),
                    Modifier.width(148.dp), settingsField = true, compact = false) {}
            }
        }
        onNodeWithTag("language").assertHeightIsEqualTo(36.dp).performClick()
        onNodeWithTag("languageMenu").assertWidthIsEqualTo(208.dp)
        onNodeWithTag("en").assertIsSelected()
    }

    @Test
    fun arrowNavigationDoesNotChangeTheValueUntilCommit() = runComposeUiTest {
        var selected by mutableIntStateOf(0)
        val choices = listOf("Everything", "Playing", "Favorite")
        setContent {
            MomentlyTheme {
                StitchSelect(choices[selected], "filter", choices.mapIndexed { index, text ->
                    SelectOption(text, "row$index", index == selected, dividerBefore = index > 0)
                }, icon = Glyph.Filter) { selected = it }
            }
        }
        val trigger = onNodeWithTag("filter")
        trigger.assertHeightIsEqualTo(32.dp).requestFocus().performKeyInput { pressKey(Key.DirectionDown) }
        onNodeWithTag("filterMenu").assertWidthIsEqualTo(192.dp)
        onNodeWithTag("row0").assertIsSelected().assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        onNodeWithTag("row1").assertIsFocused().assertIsNotSelected().performKeyInput { pressKey(Key.Escape) }
        onNodeWithTag("filterMenu").assertDoesNotExist()
        assertEquals(0, selected)
        trigger.assertIsFocused().performClick()
        onNodeWithTag("row0").performKeyInput { pressKey(Key.DirectionUp) }
        onNodeWithTag("row2").assertIsFocused().performKeyInput { pressKey(Key.Enter) }
        trigger.assertTextContains("Favorite")
        assertEquals(2, selected)
        trigger.performClick()
        onNodeWithTag("row2").assertIsSelected().assertIsFocused()
    }

    @Test
    fun fieldMatchesItsAnchorAndClosesIfPermissionIsLost() = runComposeUiTest {
        var enabled by mutableStateOf(true)
        setContent {
            MomentlyTheme {
                StitchSelect("Daily", "schedule", listOf(
                    SelectOption("Daily", "day", true, hint = "Power saver"),
                    SelectOption("Manual", "manual", false),
                ), Modifier.width(260.dp), field = true, enabled = enabled, compact = true) {
                    error("Disabling the control must not change the schedule")
                }
            }
        }
        onNodeWithTag("schedule").assertHeightIsEqualTo(48.dp).performClick()
        onNodeWithTag("scheduleMenu").assertWidthIsEqualTo(260.dp)
        onNodeWithTag("day").assertHeightIsEqualTo(48.dp).assertIsSelected().assertTextContains("Power saver")
        runOnIdle { enabled = false }
        onNodeWithTag("scheduleMenu").assertDoesNotExist()
        onNodeWithTag("schedule").assertIsNotEnabled()
    }
}
