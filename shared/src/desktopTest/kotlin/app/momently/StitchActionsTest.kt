package app.momently

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class StitchActionsTest {
    @Test
    fun disabledActionsIgnoreTouchesAndTheDialogRequiresConfirmation() = runDesktopComposeUiTest(390, 620) {
        var confirms = 0
        setContent {
            MomentlyTheme {
                var open by remember { mutableStateOf(false) }
                val field = rememberTextFieldState()
                Column {
                    StitchSearch(field, "Find a title", Modifier.testTag("find"))
                    StitchButton({ open = true }, Modifier.testTag("apply"), enabled = field.text.isNotBlank()) {
                        Text("Add")
                    }
                    if (open) StitchAlertDialog(
                        onDismissRequest = { open = false },
                        title = { Text("Add title") },
                        text = { Text(field.text.toString()) },
                        dismissButton = {
                            StitchTextButton({ open = false }, Modifier.testTag("cancel")) { Text("Cancel") }
                        },
                        confirmButton = {
                            StitchOutlinedButton({ confirms++; open = false }, Modifier.testTag("ok")) { Text("Confirm") }
                        },
                    )
                }
            }
        }
        val apply = onNodeWithTag("apply")
        apply.assertIsNotEnabled().performTouchInput { click() }
        onNodeWithTag("ok").assertDoesNotExist()
        val search = onNodeWithTag("find")
        search.assertHeightIsAtLeast(40.dp).performTextInput("海岸线")
        apply.assertIsEnabled().requestFocus().performKeyInput { pressKey(Key.Enter) }
        onNodeWithTag("cancel").assertIsDisplayed().performClick()
        assertEquals(0, confirms)
        search.assertTextContains("海岸线")
        apply.performClick()
        onNodeWithTag("ok").assertIsDisplayed().requestFocus().performKeyInput { pressKey(Key.Enter) }
        onNodeWithTag("ok").assertDoesNotExist()
        assertEquals(1, confirms)
    }

    @Test
    fun compactIconHasOneTouchTargetAndExposesToggleState() = runDesktopComposeUiTest(320, 480) {
        var selected by mutableStateOf(false)
        setContent {
            MomentlyTheme {
                CompositionLocalProvider(LocalShellCompact provides true) {
                    Column {
                        StitchIconToggleButton(selected, { selected = it }, Modifier.testTag("favorite")) {
                            StitchIcon(Glyph.Heart)
                        }
                        StitchIconButton({ selected = false }, Modifier.testTag("clear"), enabled = selected) {
                            StitchIcon(Glyph.Close)
                        }
                    }
                }
            }
        }
        val favorite = onNodeWithTag("favorite")
        val clear = onNodeWithTag("clear")
        clear.assertIsNotEnabled()
        favorite.assertIsOff().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        favorite.assertIsOn()
        clear.assertIsEnabled().performTouchInput { click() }
        favorite.assertIsOff()
    }
}
