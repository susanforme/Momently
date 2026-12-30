package app.momently

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import java.io.File
import kotlin.test.*
import kotlinx.coroutines.*

@OptIn(ExperimentalTestApi::class)
class FontSettingsTest {
    private class Preferences : AppearanceStore {
        var value: String? = null
        var writable = true
        override fun read(key: String) = value
        override fun write(key: String, value: String) {
            check(writable)
            this.value = value
        }
    }

    private class Documents : FontFiles {
        var pick: ByteArray? = null
        var stored: ByteArray? = null
        var writable = true
        var reads = 0
        override suspend fun openFont() = pick
        override suspend fun readFont(): ByteArray? { reads++; return stored }
        override suspend fun replaceFont(bytes: ByteArray) { check(writable); stored = bytes }
        override suspend fun removeFont() { check(writable); stored = null }
    }

    private fun fixture(name: String = "bold") =
        File("src/commonMain/composeResources/font/schibsted_$name.ttf").readBytes()

    private suspend fun FontSettingsState.idle() = withTimeout(10_000) {
        while (busy) delay(5)
    }

    @Test
    fun restoresOnlyValidPreferencesAndCanRetryUnavailableStorage() = runBlocking {
        val prefs = Preferences().apply { value = "Unsupported/65536" }
        val files = Documents()
        val state = FontSettingsState(prefs, files, this)
        assertEquals(AppFont.Stitch, state.family)
        assertEquals(100, state.percent)
        assertNull(state.resolvedFamily())
        state.resize(-1)
        state.select(AppFont.Imported)
        assertEquals(AppFont.Stitch, state.family)
        prefs.writable = false
        state.select(AppFont.Serif)
        assertEquals(FontProblem.Preference, state.problem)
        prefs.writable = true
        state.retry()
        assertNull(state.problem)
        state.resize(120)
        val restored = FontSettingsState(prefs, files, this)
        assertEquals(120, restored.percent)
        assertSame(FontFamily.Serif, restored.resolvedFamily())
        assertEquals(0, files.reads)
    }

    @Test
    fun failedImportAndRemovalPreserveTheLastUsableTypefaceAndRecoverAfterRestart() = runBlocking {
        val prefs = Preferences()
        val files = Documents()
        val state = FontSettingsState(prefs, files, this)
        val original = fixture()
        files.pick = original
        state.importFile()
        state.idle()
        assertEquals(AppFont.Imported, state.family)
        val active = assertNotNull(state.custom)
        for (bad in listOf(byteArrayOf(0), fixture("semibold"))) {
            files.writable = false
            files.pick = bad
            state.importFile()
            state.idle()
            assertEquals(FontProblem.Import, state.problem)
            assertSame(active, state.custom)
            assertContentEquals(original, files.stored)
        }
        state.removeFile()
        state.idle()
        assertEquals(FontProblem.Remove, state.problem)
        assertSame(active, state.custom)
        files.writable = true
        files.stored = byteArrayOf(0)
        val reopened = FontSettingsState(prefs, files, this)
        reopened.loadIfNeeded()
        reopened.idle()
        assertNull(reopened.resolvedFamily())
        assertTrue(reopened.hasFile)
        assertEquals(FontProblem.Load, reopened.problem)
        files.stored = original
        reopened.retry()
        reopened.idle()
        assertNotNull(reopened.resolvedFamily())
        reopened.reset()
        assertContentEquals(original, files.stored)
        reopened.select(AppFont.Imported)
        reopened.removeFile()
        reopened.idle()
        assertNull(files.stored)
        assertEquals(AppFont.Stitch, FontSettingsState(prefs, files, this).family)
    }

    @Test
    fun bilingualPreviewScalesTypographyWithoutChangingSystemDensityAndRequiresConfirmation() {
        val prefs = Preferences()
        val files = Documents().apply { pick = fixture() }
        var family: FontFamily? = null
        var size = 0f
        var system = 0f
        runComposeUiTest {
            setContent {
                val state = rememberFontSettings(prefs, files)
                CompositionLocalProvider(LocalFonts provides state, LocalDensity provides Density(1f, 1.25f)) {
                    MomentlyTheme {
                        val text = MaterialTheme.typography.bodyMedium
                        val density = LocalDensity.current
                        SideEffect {
                            size = text.fontSize.value
                            family = text.fontFamily
                            system = density.fontScale
                        }
                        Box(Modifier.width(320.dp)) { FontSettings() }
                    }
                }
            }
            fun await(tag: String): SemanticsNodeInteraction {
                waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                    onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
                }
                return onNodeWithTag(tag)
            }
            fun click(tag: String) = await(tag).performScrollTo().performClick()
            await("appearanceFonts").performClick()
            await("fontPreview").assertTextContains("Land and Sea", substring = true)
            click("fontFamily-Serif")
            click("fontSize-150")
            await("fontSize-150").assertIsSelected()
            runOnIdle {
                assertSame(FontFamily.Serif, family)
                assertEquals(21f, size)
                assertEquals(1.25f, system)
            }
            click("fontImport")
            await("fontFamily-Imported").assertIsSelected()
            click("fontImport")
            click("fontCancel")
            click("fontReset")
            await("fontSize-100").assertIsSelected()
            await("fontFamily-Stitch").assertIsSelected()
            click("fontRemove")
            click("fontCancel")
            assertNotNull(files.stored)
            click("fontRemove")
            click("fontConfirm")
            await("fontImport")
            onNodeWithTag("fontRemove").assertDoesNotExist()
            assertNull(files.stored)
            await("fontClose").performClick()
            onNodeWithTag("fontDialog").assertDoesNotExist()
        }
    }
}
