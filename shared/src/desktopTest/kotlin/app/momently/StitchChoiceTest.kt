package app.momently

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class StitchChoiceTest {
    @Test
    fun selectionAndKeyboardActivationRespectDisabledControls() = runComposeUiTest {
        var selected by mutableStateOf(false)
        var enabled by mutableStateOf(true)
        var commits = 0
        setContent {
            MomentlyTheme {
                Column {
                    StitchChoice(selected, { selected = !selected }, { Text("Conflicts") },
                        Modifier.testTag("choice"), enabled = enabled, removable = true)
                    SettingsButton("Apply", "apply", { commits++ }, enabled = enabled && selected, filled = true)
                    SettingsEntry("Details", "details", enabled = enabled) { commits++ }
                }
            }
        }
        val choice = onNodeWithTag("choice")
        val apply = onNodeWithTag("apply")
        val details = onNodeWithTag("details")
        apply.assertIsNotEnabled().performTouchInput { click() }
        assertEquals(0, commits)
        choice.assertIsNotSelected().requestFocus().assertIsFocused().performKeyInput { pressKey(Key.Enter) }
        choice.assertIsSelected()
        apply.assertIsEnabled().assertHeightIsAtLeast(40.dp).requestFocus().assertIsFocused()
            .performKeyInput { pressKey(Key.Enter) }
        details.requestFocus().assertIsFocused().performKeyInput { pressKey(Key.Enter) }
        runOnIdle {
            assertEquals(2, commits)
            enabled = false
        }
        listOf(choice, apply, details).forEach { it.assertIsNotEnabled().performTouchInput { click() } }
        choice.assertIsSelected()
        runOnIdle {
            assertEquals(2, commits)
            enabled = true
        }
        choice.performClick().assertIsNotSelected()
        apply.assertIsNotEnabled()
    }

    @Test
    fun horizontalToolbarsRetainTheirLabelsUnderUnboundedWidth() = runComposeUiTest {
        setContent {
            MomentlyTheme {
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    StitchChoice(false, {}, { Text("Provider") })
                    StitchChoice(true, {}, { Text("Release") }, removable = true)
                    SettingsAction("Settings", "settings", Glyph.Settings) {}
                }
            }
        }
        for (text in listOf("Provider", "Release", "Settings")) {
            onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed().assertWidthIsAtLeast(24.dp)
        }
    }

    @Test
    fun largeTypeWrapsWithBothIconsAndMaintainsMobileTouchTargets() = runComposeUiTest {
        var labelLayout: TextLayoutResult? = null
        val label = "Include downloaded artwork and original files"
        setContent {
            MomentlyTheme {
                CompositionLocalProvider(LocalShellCompact provides true,
                    LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                    Column(Modifier.width(280.dp)) {
                        StitchChoice(true, {}, { Text(label, onTextLayout = { labelLayout = it }) },
                            Modifier.testTag("choice"), leadingIcon = { StitchIcon(Glyph.Backup, Modifier.size(16.dp)) },
                            trailingIcon = { StitchIcon(Glyph.Check, Modifier.size(16.dp).testTag("check")) })
                        SettingsAction("Save", "save", condensed = true) {}
                        SettingsSegment("segment", "Daily", true, true) {}
                        SettingsEntry("Versions", "details") {}
                    }
                }
            }
        }
        onNodeWithTag("choice").assertIsSelected().assertTextContains(label).assertHeightIsAtLeast(48.dp)
        onNodeWithTag("check", useUnmergedTree = true).assertIsDisplayed().assertWidthIsEqualTo(16.dp)
        onNodeWithTag("save").assertHeightIsAtLeast(48.dp)
        onNodeWithTag("segment").assertHeightIsAtLeast(44.dp).assertIsSelected()
        onNodeWithTag("details").assertHeightIsAtLeast(48.dp)
        runOnIdle {
            val result = assertNotNull(labelLayout)
            assertTrue(result.lineCount > 1)
            assertFalse(result.hasVisualOverflow)
        }
    }
}
