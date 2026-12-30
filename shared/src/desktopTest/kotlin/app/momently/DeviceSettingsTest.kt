package app.momently

import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class DeviceSettingsTest {
    @Test
    fun settingsShowOnlyTheControlsTheDeviceProvides() = runComposeUiTest {
        val host = object : DeviceSettings {
            @Composable override fun UpdateNotice() { Text("Update available") }
            @Composable override fun DirectorySettings() { Text("Choose folder") }
        }
        val appearance = AppearanceState(object : AppearanceStore {
            override fun read(key: String): String? = null
            override fun write(key: String, value: String) = Unit
        })
        var active by mutableStateOf<DeviceSettings?>(null)
        setContent {
            CompositionLocalProvider(LocalAppearance provides appearance, LocalDeviceSettings provides active) {
                MomentlyTheme { AppearanceScreen({}, {}, {}) }
            }
        }
        onNodeWithText("Update available").assertDoesNotExist()
        onNodeWithText("Choose folder").assertDoesNotExist()
        runOnIdle { active = host }
        onNodeWithText("Update available").performScrollTo().assertIsDisplayed()
        onNodeWithText("Choose folder").performScrollTo().assertIsDisplayed()
    }
}
