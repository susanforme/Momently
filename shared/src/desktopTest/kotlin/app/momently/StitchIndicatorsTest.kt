package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class StitchIndicatorsTest {
    @Test
    fun passiveCheckboxLeavesOneTargetAndDisabledControlsIgnoreTouches() = runComposeUiTest {
        var enabled by mutableStateOf(true)
        var checked by mutableStateOf(false)
        var selected by mutableStateOf(false)
        var switched by mutableStateOf(false)
        var changes = 0
        setContent {
            MomentlyTheme {
                Column {
                    Row(Modifier.testTag("row").toggleable(checked, enabled, Role.Checkbox) {
                        checked = it
                        changes++
                    }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        StitchCheckbox(checked, null, Modifier.testTag("mark"), enabled)
                        Text("Include artwork")
                    }
                    StitchRadioButton(selected, { selected = true; changes++ }, Modifier.testTag("radio"), enabled)
                    StitchSwitch(switched, { switched = it; changes++ }, Modifier.testTag("switch"), enabled)
                }
            }
        }
        val row = onNodeWithTag("row")
        val radio = onNodeWithTag("radio")
        val toggle = onNodeWithTag("switch")
        val checkbox = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox)
        onAllNodes(checkbox, useUnmergedTree = true).assertCountEquals(1)
        row.assert(checkbox).assertHasClickAction().assertIsOff().assertTextContains("Include artwork")
        onNodeWithTag("mark", useUnmergedTree = true)
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
            .assertHasNoClickAction().performTouchInput { click() }
        row.assertIsOn()
        radio.assertIsNotSelected().performClick().assertIsSelected()
        toggle.assertIsOff().performClick().assertIsOn()
        runOnIdle {
            assertEquals(3, changes)
            enabled = false
        }
        listOf(row, radio, toggle).forEach {
            it.assertIsNotEnabled().assertHeightIsAtLeast(48.dp).performTouchInput { click() }
        }
        row.assertIsOn()
        toggle.assertIsOn()
        runOnIdle { assertEquals(3, changes) }
    }

    @Test
    fun reducedMotionKeepsKnownZeroDistinctFromStaticLoadingFeedback() = runComposeUiTest {
        var progress by mutableFloatStateOf(0f)
        setContent {
            MomentlyTheme {
                CompositionLocalProvider(LocalReducedMotion provides true) {
                    Column {
                        StitchProgress(Modifier.testTag("known")) { progress }
                        StitchProgress(Modifier.testTag("unknown"))
                        StitchSpinner(Modifier.testTag("spinner"))
                    }
                }
            }
        }
        fun range(value: ProgressBarRangeInfo) =
            SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, value)
        val loading = range(ProgressBarRangeInfo.Indeterminate)
        val known = onNodeWithTag("known")
        known.assert(range(ProgressBarRangeInfo(0f, 0f..1f))).assertHeightIsEqualTo(6.dp)
        onNodeWithTag("unknown").assert(loading).assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        onNodeWithTag("spinner").assert(loading).assertTextContains("…")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription))
        runOnIdle { progress = 1.5f }
        known.assert(range(ProgressBarRangeInfo(1f, 0f..1f)))
        runOnIdle { progress = Float.NaN }
        known.assert(loading).assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text))
    }
}
