package app.momently

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import java.awt.Insets
import java.awt.Rectangle
import kotlin.test.Test
import kotlin.test.assertEquals

class WindowLayoutTest {
    private val primary = Rectangle(0, 30, 1280, 650)
    private val left = Rectangle(-1920, 0, 1920, 1080)

    @Test
    fun maximizeUsesTheCurrentDisplaysVirtualCoordinatesAndExcludesItsTaskbar() {
        assertEquals(Rectangle(-1872, 0, 1872, 1080), workArea(left, Insets(0, 48, 0, 0)))
        assertEquals(Rectangle(1280, -160, 1440, 854),
            workArea(Rectangle(1280, -160, 1440, 900), Insets(0, 0, 46, 0)))
    }

    @Test
    fun retainsNegativeCoordinatesAndHandlesAnUnpluggedMonitor() {
        val window = WindowLayout(-1550, 135, 1024, 750, true)
        assertEquals(window, restoreLayout(window.encode(), listOf(primary, left)))
        assertEquals(WindowLayout(128, 30, 1024, 650, true), restoreLayout(window.encode(), listOf(primary)))
    }

    @Test
    fun damagedSettingsAndOffscreenTitleBarsAreRecoverable() {
        val screens = listOf(primary)
        val fallback = WindowLayout(60, 30, 1160, 650, false)
        for (text in listOf(null, "", "2,3,0,-1,true", "x,3,440,440,true", "0,0,1200,980,bad")) {
            assertEquals(fallback, restoreLayout(text, screens))
        }
        assertEquals(WindowLayout(280, 30, 1000, 550, false), restoreLayout("800,-40,1000,550,false", screens))
    }

    @Test
    fun maximizeAndMinimizeNeverOverwriteTheFloatingBounds() {
        val old = WindowLayout(0, 30, 790, 510, false)
        val state = WindowState(position = WindowPosition(20.dp, 40.dp), width = 880.dp, height = 610.dp)
        assertEquals(WindowLayout(20, 40, 880, 610, false), old.update(state))
        state.placement = WindowPlacement.Maximized
        assertEquals(old.copy(maximized = true), old.update(state))
        state.isMinimized = true
        assertEquals(old, old.update(state))
    }
}
