package app.momently

import java.awt.Toolkit
import kotlin.test.*

class DesktopMotionTest {
    @Test
    fun linuxDistinguishesAnUnavailablePreferenceFromEnabledAnimations() {
        assertEquals(true, reducedFromXSettings(0))
        assertEquals(false, reducedFromXSettings(1))
        assertEquals(true, reducedFromXSettings(false))
        assertEquals(false, reducedFromXSettings(true))
        assertNull(reducedFromXSettings(null))
        assertNull(reducedFromXSettings(2))
        assertNull(reducedFromXSettings("false"))
    }

    @Test
    fun readsTheHostPreferenceWithoutChangingIt() {
        val toolkit = Toolkit.getDefaultToolkit()
        val os = System.getProperty("os.name")
        when {
            os.startsWith("Mac") -> assertNotNull(desktopReducedMotion(DesktopPlatform.Mac))
            os.startsWith("Windows") -> assertNotNull(desktopReducedMotion(DesktopPlatform.Windows))
            else -> assertEquals(
                reducedFromXSettings(toolkit.getDesktopProperty("gnome.Gtk/EnableAnimations")),
                desktopReducedMotion(DesktopPlatform.Linux),
            )
        }
    }
}
