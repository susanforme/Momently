package app.momently

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class WindowHeaderTest {
    @Test
    fun doubleClickTogglesOnlyFromTheDragRegion() = runComposeUiTest {
        var maximized by mutableStateOf(false)
        var searches = 0
        val toggle = { maximized = !maximized }
        setContent {
            val controls = DesktopWindowControls(DesktopPlatform.Windows, maximized, {}, toggle, {}) { modifier ->
                Box(modifier.headerDoubleClick(toggle))
            }
            CompositionLocalProvider(LocalDesktopWindow provides controls) {
                MomentlyTheme {
                    Box(Modifier.width(960.dp)) {
                        DesktopBar(ShellPage.Library) { searches++ }
                    }
                }
            }
        }
        val header = onNodeWithTag("windowHeader")
        header.performMouseInput { rightClick(Offset(180f, center.y)) }
        onNodeWithTag("windowMaximize").assertIsDisplayed()
        header.performMouseInput { doubleClick(Offset(180f, center.y)) }
        onNodeWithTag("windowRestore").assertIsDisplayed()
        onNodeWithTag("librarySearch").performMouseInput { doubleClick() }
        onNodeWithTag("windowRestore").assertIsDisplayed()
        runOnIdle { assertEquals(2, searches) }
        header.performMouseInput { doubleClick(Offset(180f, center.y)) }
        onNodeWithTag("windowMaximize").assertIsDisplayed()
    }

    @Test
    fun customButtonsRouteToTheWindowAndNeverDuplicateMacControls() = runComposeUiTest {
        var os by mutableStateOf(DesktopPlatform.Linux)
        var maximized by mutableStateOf(false)
        var searches = 0
        var minimized = 0
        var closed = 0
        setContent {
            val controls = DesktopWindowControls(os, maximized, { minimized++ }, { maximized = !maximized }, { closed++ }) {}
            CompositionLocalProvider(LocalDesktopWindow provides controls) {
                MomentlyTheme {
                    Box(Modifier.width(if (os == DesktopPlatform.Windows) 320.dp else 960.dp)) {
                        DesktopBar(ShellPage.Library) { searches++ }
                    }
                }
            }
        }
        onNodeWithText("Ctrl K").assertIsDisplayed()
        for (desktop in listOf(DesktopPlatform.Linux, DesktopPlatform.Windows)) {
            runOnIdle { os = desktop }
            onNodeWithTag("librarySearch").assertIsDisplayed().performClick()
            onNodeWithTag("windowMinimize").assertIsDisplayed().performClick()
            onNodeWithTag("windowMaximize").assertIsDisplayed().performClick()
            onNodeWithTag("windowRestore").assertIsDisplayed().performClick()
            onNodeWithTag("windowClose").assertIsDisplayed().performClick()
        }
        runOnIdle { os = DesktopPlatform.Mac }
        onNodeWithText("⌘K").assertIsDisplayed()
        onNodeWithTag("windowClose").assertDoesNotExist()
        onNodeWithTag("windowMaximize").assertDoesNotExist()
        onNodeWithTag("windowMinimize").assertDoesNotExist()
        assertEquals(2, searches)
        assertEquals(2, minimized)
        assertEquals(2, closed)
    }
}
