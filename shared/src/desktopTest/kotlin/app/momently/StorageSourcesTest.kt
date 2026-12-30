package app.momently

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.media.VaultTarget
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class StorageSourcesTest {
    private class Store : AppearanceStore {
        val values = mutableMapOf<String, String>()
        override fun read(key: String) = values[key]
        override fun write(key: String, value: String) { values[key] = value }
    }

    @Test fun artworkOnlyAppliesToNewBackups() {
        val directory = java.nio.file.Files.createTempDirectory("storage-sources")
        val library = app.momently.data.openMediaLibrary(directory.resolve("library.db"))
        try {
            checkSources(library.enrichment)
        } finally {
            library.close()
            directory.toFile().deleteRecursively()
        }
    }

    private fun checkSources(enrichment: app.momently.media.EnrichmentStore) = runComposeUiTest {
        val store = Store()
        var appearance by mutableStateOf(AppearanceState(store))
        var target by mutableStateOf(VaultTarget.LOCAL)
        lateinit var form: VaultForm
        var opened = false
        setContent {
            CompositionLocalProvider(LocalAppearance provides appearance) {
                WithMetadata(enrichment, NoDocuments) {
                    Column {
                        CompactSources(true) { opened = true }
                        form = rememberVaultForm(target)
                    }
                }
            }
        }
        onNodeWithTag("syncArtwork").assertIsOff().performClick().assertIsOn()
        runOnIdle {
            assertFalse(form.settings().artwork)
            appearance = AppearanceState(store)
            target = VaultTarget.WEBDAV
        }
        onNodeWithTag("syncArtwork").assertIsOn()
        onNodeWithTag("sourceRestricted").assertHasNoClickAction()
        onNodeWithTag("sourceGames").assertHasClickAction()
        onNodeWithTag("sourceFilm").performClick()
        runOnIdle {
            assertTrue(opened)
            assertTrue(form.settings().artwork)
        }
    }
}
