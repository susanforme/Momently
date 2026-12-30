package app.momently

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.momently.data.openMediaLibrary
import app.momently.media.VaultSettings
import java.nio.file.Files
import kotlin.test.Test
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class RetentionScreenTest {
    @Test fun changingPinsInvalidatesTheReviewAndOnlySavedChoicesSurviveReopening() {
        val root = Files.createTempDirectory("retention-screen")
        val library = openMediaLibrary(root.resolve("local.db"))
        try {
            val vault = checkNotNull(library.backup.vault)
            val version = runBlocking {
                library.movies.addMovie("First", null, null, null)
                vault.backup(VaultSettings(encrypted = false))
            }
            runComposeUiTest {
                setContent {
                    MomentlyTheme {
                        Box(Modifier.width(320.dp)) { VaultScreen(vault, {}, {}) }
                    }
                }
                fun await(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() &&
                            onAllNodesWithTag("vaultBusy").fetchSemanticsNodes().isEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                fun click(tag: String) = await(tag).performScrollTo().performClick()
                val pin = "vaultPin-" + version.id
                click("vaultEncrypt")
                click("vaultHistory")
                click("vaultRetentionOpen")
                click("vaultKeep-10")
                click("vaultRetention")
                await("vaultRetentionSave").assertIsEnabled()
                click(pin)
                onNodeWithTag("vaultRetentionSave").assertDoesNotExist()
                click("vaultRetentionOpen")
                click("vaultRetentionOpen")
                await("vaultKeep-5").assertIsSelected()
                await(pin).assertIsNotSelected()
                click("vaultKeep-30")
                click(pin)
                click("vaultRetention")
                click("vaultRetentionSave")
                await("vaultNotice")
                click("vaultRetentionOpen")
                await(pin).assertIsSelected()
                await("vaultKeep-30").assertIsSelected()
            }
        } finally {
            library.close()
            root.toFile().deleteRecursively()
        }
    }
}
