package app.momently

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.momently.media.*
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class LanguageSettingsTest {
    @Test fun simplifiedMetadataPrefersScriptAndRegionOverGenericOrTraditionalLabels() {
        val tags = listOf("zh-Hant", "zh", "zh_TW", "en-US", "zh-CN", "zh-Hans-CN")
        assertEquals(listOf("zh-Hans-CN", "zh-CN", "zh", "en-US", "zh-Hant", "zh_TW"),
            tags.sortedBy { metadataLanguageRank(it, "zh") })
        assertEquals("en-US", tags.minBy { metadataLanguageRank(it, "en") })
    }

    private class Memory : AppearanceStore {
        val values = mutableMapOf<String, String>()
        var available = true
        override fun read(key: String): String? = values[key]
        override fun write(key: String, value: String) {
            check(available)
            values[key] = value
        }
    }

    @Test
    fun defaultsAndRetryAreIndependentOfAppearanceAndEachOther() {
        val store = Memory()
        store.values[UiLanguageKey] = "unsupported"
        val state = AppearanceState(store)
        assertEquals(LanguageChoice.Follow, state.uiLanguage)
        assertEquals(LanguageChoice.Follow, state.metadataLanguage)
        state.select(AppearanceMode.Dark)
        store.available = false
        state.selectUiLanguage(LanguageChoice.English)
        state.selectMetadataLanguage(LanguageChoice.Chinese)
        assertTrue(state.uiTemporary && state.metadataTemporary)
        store.available = true
        state.selectMetadataLanguage(LanguageChoice.Chinese)
        assertFalse(state.metadataTemporary)
        assertTrue(state.uiTemporary)
        assertEquals(LanguageChoice.Follow, AppearanceState(store).uiLanguage)
        state.selectUiLanguage(LanguageChoice.English)
        assertFalse(state.uiTemporary)
        val restored = AppearanceState(store)
        assertEquals(AppearanceMode.Dark, restored.mode)
        assertEquals(LanguageChoice.English, restored.uiLanguage)
        assertEquals(LanguageChoice.Chinese, restored.metadataLanguage)
    }

    @Test
    fun switchesVisibleStringsInPlaceAndRestoresFollowing() {
        val initial = Locale.getDefault()
        try {
            runComposeUiTest {
                val store = Memory()
                val state = AppearanceState(store)
                var metadata = ""
                setContent {
                    CompositionLocalProvider(LocalAppearance provides state, LocalShellCompact provides true) {
                        MomentlyTheme {
                            metadata = preferredMetadataLanguage()
                            Box(Modifier.width(320.dp)) { AppearanceScreen({}, {}, {}) }
                        }
                    }
                }
                fun select(tag: String) {
                    val field = tag.substringBefore("-")
                    onNodeWithTag(field).performScrollTo().performClick()
                    onNodeWithTag(tag).performClick()
                    onNodeWithTag(field).performScrollTo().performClick()
                    onNodeWithTag(tag).assertIsSelected()
                    onNodeWithTag(field + "Close").performClick()
                    onNodeWithTag(tag).assertDoesNotExist()
                }
                select("uiLanguage-zh")
                onNodeWithText("设置").assertExists()
                onNodeWithText("设置应用程序的显示语言").assertDoesNotExist()
                onNodeWithText("设置刮削与展示媒体资料的优先语言").assertDoesNotExist()
                onNodeWithText("自动快照 · 归档导入恢复", substring = true).assertDoesNotExist()
                runOnIdle { assertEquals("zh", metadata) }
                select("metadataDefault-en")
                onNodeWithText("设置").assertExists()
                runOnIdle { assertEquals("en", metadata) }
                select("uiLanguage-en")
                onNodeWithText("Settings").assertExists()
                select("uiLanguage-zh")
                runOnIdle { assertEquals("en", metadata) }
                select("metadataDefault-follow")
                runOnIdle { assertEquals("zh", metadata) }
                select("uiLanguage-follow")
                runOnIdle {
                    assertEquals(initial, Locale.getDefault())
                    assertEquals(LanguageChoice.Follow, AppearanceState(store).metadataLanguage)
                    assertEquals(LanguageChoice.Follow, AppearanceState(store).uiLanguage)
                }
            }
        } finally {
            Locale.setDefault(initial)
        }
    }

    @Test
    fun desktopMenusSeparateInterfaceAndMetadataChoices() = runComposeUiTest {
        val state = AppearanceState(Memory())
        setContent { MomentlyTheme { androidx.compose.foundation.layout.Column { LanguageSettings(state) } } }
        onNodeWithTag("uiLanguage").performClick()
        onNodeWithTag("uiLanguage-follow").assertIsSelected()
        onNodeWithTag("uiLanguage-zh").performClick()
        onNodeWithTag("uiLanguageMenu").assertDoesNotExist()
        onNodeWithTag("metadataDefault").performClick()
        onNodeWithTag("metadataDefault-follow").assertIsSelected()
        onNodeWithTag("metadataDefault-en").performClick()
        runOnIdle {
            assertEquals(LanguageChoice.Chinese, state.uiLanguage)
            assertEquals(LanguageChoice.English, state.metadataLanguage)
        }
    }

    @Test
    fun movieLookupUsesSavedLanguageAndHonorsSingleSearchOverride() = runComposeUiTest {
        val store = Memory()
        val state = AppearanceState(store)
        state.selectMetadataLanguage(LanguageChoice.Chinese)
        val requests = CopyOnWriteArrayList<String>()
        val service = object : MetadataService {
            override suspend fun search(
                provider: ProviderId, kind: MediaKind, query: String, language: String,
            ): List<MetadataCandidate> {
                requests.add(language)
                return emptyList()
            }
            override suspend fun download(source: ArtworkSource, url: String): Artwork = error("Unexpected download")
        }
        setContent {
            CompositionLocalProvider(LocalAppearance provides state) {
                MomentlyTheme { MovieLookup("An English Title", service, {}, {}) }
            }
        }
        onNodeWithTag("metadataLanguage-zh").assertIsSelected()
        assertTrue(requests.isEmpty())
        onNodeWithTag("metadataSearch").performScrollTo().performClick()
        waitUntil(timeoutMillis = 5_000) { requests.size == 1 }
        onNodeWithTag("metadataLanguage-en").performScrollTo().performClick().assertIsSelected()
        onNodeWithTag("metadataSearch").performScrollTo().performClick()
        waitUntil(timeoutMillis = 5_000) { requests.size == 2 }
        assertEquals(listOf("zh", "en"), requests.toList())
        assertEquals(LanguageChoice.Chinese, AppearanceState(store).metadataLanguage)
    }
}
