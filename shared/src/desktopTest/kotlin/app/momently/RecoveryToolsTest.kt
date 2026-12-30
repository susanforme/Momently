package app.momently

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.momently.data.openMediaLibrary
import app.momently.data.verifyDesktopRecovery
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class RecoveryToolsTest {
    @Test fun largeArchivesHaveBoundedPagesAndKeepEndpointButtonsDisabled() = runComposeUiTest {
        val items = (1..1000).toList()
        var shown = emptyList<Int>()
        setContent {
            MomentlyTheme {
                androidx.compose.foundation.layout.Column {
                    val page = vaultPage(items, true)
                    androidx.compose.runtime.SideEffect { shown = page }
                }
            }
        }
        onNodeWithTag("vaultPrevious").assertIsNotEnabled()
        runOnIdle { assertEquals((1..25).toList(), shown) }
        repeat(39) { onNodeWithTag("vaultNext").performClick() }
        onNodeWithTag("vaultNext").assertIsNotEnabled()
        runOnIdle { assertEquals((976..1000).toList(), shown) }
        onNodeWithTag("vaultPrevious").performClick()
        runOnIdle { assertEquals((951..975).toList(), shown) }
    }

    @Test fun trialAndArchivingRequireSeparateConsentAndTheCopyIsDiscoverable() {
        val folder = Files.createTempDirectory("recovery-screen")
        val library = openMediaLibrary(folder.resolve("test.db"))
        try {
            val vault = checkNotNull(library.backup.vault)
            val settings = VaultSettings(password = "local test phrase")
            val version = runBlocking {
                library.movies.addMovie("Example", null, null, null)
                vault.backup(settings)
            }
            var staged = false
            val tools = RecoveryTools({ source, destination, snapshot, head ->
                source.verifyDesktopRecovery(destination, snapshot, head)
            }, { source, destination, snapshot, head ->
                assertSame(vault, source)
                assertEquals(settings.password, destination.password)
                assertEquals(version.id, head)
                assertEquals(version.id, snapshot.id)
                staged = true
            })
            runComposeUiTest {
                setContent {
                    MomentlyTheme {
                        CompositionLocalProvider(LocalRecoveryTools provides tools) {
                            Box(Modifier.width(320.dp)) { VaultScreen(vault, {}, {}) }
                        }
                    }
                }
                fun await(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 30_000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() &&
                            onAllNodesWithTag("vaultBusy").fetchSemanticsNodes().isEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                fun click(tag: String) = await(tag).performScrollTo().performClick()
                await("vaultPassword").performScrollTo().performTextInput(settings.password)
                click("vaultHistory")
                val trial = "vaultTrial-" + version.id
                click(trial)
                click("vaultCancel")
                onNodeWithTag("vaultTrialResult").assertDoesNotExist()
                click(trial)
                click("vaultConfirm")
                await("vaultTrialSummary").assertExists()
                click("vaultRollback")
                click("vaultCancel")
                assertFalse(staged)
                click("vaultRetentionOpen")
                onNodeWithTag("vaultRollback").assertDoesNotExist()
                click("vaultRetention")
                click("vaultArchive")
                click("vaultCancel")
                val retention = vault as VaultRetention
                assertTrue(runBlocking { retention.localArchives().isEmpty() })
                click("vaultArchive")
                click("vaultConfirm")
                val result = await("vaultArchiveResult")
                val alias = runBlocking { retention.localArchives().single() }
                result.assertTextContains(alias, substring = true)
                await("vaultBack").performClick()
                click("vaultLocalArchives")
                click("vaultLocal-" + alias)
                await("vaultLocation").assertTextContains(alias)
                await("vaultHistory").assertIsNotEnabled()
                await("vaultPassword").performScrollTo().performTextInput(settings.password)
                click("vaultHistory")
                val copied = runBlocking { vault.history(VaultSettings(location = alias, password = settings.password)).single() }
                await("vaultTrial-" + copied.id).assertExists()
                await("vaultBack").performClick()
                await("vaultLocation").performScrollTo().performTextClearance()
                click("vaultHistory")
                click(trial)
                click("vaultConfirm")
                click("vaultRollback")
                click("vaultConfirm")
                await("vaultNotice")
                assertTrue(staged)
            }
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }
}
