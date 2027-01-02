package app.momently

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class StitchScrollTest {
    @Test fun thumbDragsUseTheExistingStateAndDoNotActivateContent() = runDesktopComposeUiTest(600, 400) {
        val form = ScrollState(0)
        val list = LazyListState()
        val grid = LazyGridState()
        val tabs = ScrollState(0)
        var clicks = 0
        setContent {
            MomentlyTheme {
                Column {
                    Row {
                        val frame = Modifier.size(150.dp, 180.dp)
                        val item = Modifier.fillMaxWidth().height(60.dp).clickable { clicks++ }
                        Column(frame.testTag("form").stitchVerticalScroll(form)) {
                            repeat(20) { Box(item) }
                        }
                        StitchLazyColumn(frame.testTag("list"), list) { items(20) { Box(item) } }
                        StitchLazyVerticalGrid(GridCells.Fixed(2), frame.testTag("grid"), grid) {
                            items(40) { Box(item) }
                        }
                    }
                    Row(Modifier.size(240.dp, 60.dp).testTag("tabs").stitchHorizontalScroll(tabs)) {
                        repeat(20) { Box(Modifier.size(60.dp).clickable { clicks++ }) }
                    }
                }
            }
        }
        for (tag in listOf("form", "list", "grid")) {
            onNodeWithTag(tag).performMouseInput {
                moveTo(Offset(right - 4f, 10f))
                press()
                moveTo(Offset(right - 4f, centerY))
                release()
            }
        }
        onNodeWithTag("tabs").performMouseInput {
            moveTo(Offset(10f, bottom - 4f))
            press()
            moveTo(Offset(centerX, bottom - 4f))
            release()
        }
        runOnIdle {
            assertTrue(form.value > 0, "form")
            assertTrue(list.firstVisibleItemIndex > 0, "list")
            assertTrue(grid.firstVisibleItemIndex > 0, "grid")
            assertTrue(tabs.value > 0, "tabs")
            assertEquals(0, clicks)
        }
        onNodeWithTag("form").performMouseInput { click(center) }
        runOnIdle { assertEquals(1, clicks) }
    }

    @Test fun trackPagesOnlyWhenContentOverflows() = runDesktopComposeUiTest(320, 360) {
        val long = ScrollState(0)
        var clicks = 0
        setContent {
            MomentlyTheme {
                Column {
                    for ((tag, state) in listOf("short" to ScrollState(0), "long" to long)) {
                        Column(Modifier.size(150.dp).testTag(tag).stitchVerticalScroll(state)) {
                            Box(Modifier.fillMaxWidth().height(if (tag == "short") 150.dp else 800.dp)
                                .clickable { clicks++ })
                        }
                    }
                }
            }
        }
        for (tag in listOf("short", "long")) {
            onNodeWithTag(tag).performMouseInput { click(Offset(right - 4f, centerY)) }
        }
        runOnIdle {
            assertEquals(1, clicks)
            assertEquals(long.viewportSize, long.value)
        }
    }
}
