package app.momently

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.momently.data.ArchiveReport
import app.momently.data.openMediaLibrary
import app.momently.media.LibraryBackup
import java.nio.file.Files
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class SettingsDetailNavigationTest {
    @Test
    fun quickBackupRequiresConfirmationAndUsesLocalWriterWithoutPicker() {
        val directory = Files.createTempDirectory("settings-quick")
        val path = directory.resolve("journal.db")
        val library = openMediaLibrary(path)
        val output = directory.resolve("backups")
        val files = object : BackupFiles by NoDocuments, LocalBackupFiles {
            override suspend fun saveLocal(
                backup: LibraryBackup, write: suspend ((ByteArray) -> Unit) -> ArchiveReport,
            ): ArchiveReport {
                Files.createDirectories(output)
                return Files.newOutputStream(output.resolve("confirmed.zip")).use { write(it::write) }
            }
        }
        try {
            runComposeUiTest {
                setContent { App(library, files) }
                fun find(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                find("librarySettings").performClick()
                find("appearanceQuickBackup").performClick()
                find("backupEncrypt").assertIsOn()
                find("backupDismiss").performScrollTo().performClick()
                kotlin.test.assertFalse(Files.exists(output))
                find("backupBack").performClick()
                find("appearanceQuickBackup").performClick()
                find("backupEncrypt").performScrollTo().performClick()
                find("backupProceed").performScrollTo().performClick()
                waitUntil(timeoutMillis = 10_000) {
                    output.toFile().listFiles()?.singleOrNull()?.extension == "zip"
                }
                waitUntil(timeoutMillis = 10_000) {
                    onAllNodes(hasTestTag("backupBack") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
                }
            }
        } finally {
            library.close()
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun settingsKeepsNavigationAndProtectsUnfinishedWorkOnBothLayouts() {
        val directory = Files.createTempDirectory("settings-navigation")
        val library = openMediaLibrary(directory.resolve("journal.db"))
        try {
            runComposeUiTest {
                var width by mutableStateOf(390.dp)
                setContent {
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.width(width)) { App(library, NoDocuments) }
                    }
                }
                fun find(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 15_000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                fun enter(tag: String) = find(tag).performScrollTo().performClick()

                fun verifyBackupEntry() {
                    find("appearanceBackup").assertHasClickAction()
                    find("appearanceQuickBackup").assertHasClickAction()
                    listOf("settingsOpen", "settingsExport", "settingsCsv").forEach {
                        onNodeWithTag(it).assertDoesNotExist()
                    }
                }
                fun verifyArchiveActions() {
                    find("backupArtwork").assertIsOff()
                        .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
                    find("backupModePassword").assertIsSelected()
                    listOf("backupOpen", "backupExport", "backupCsv", "backupXlsx").forEach {
                        find(it).assertHasClickAction()
                    }
                }

                find("librarySettings").performClick()
                verifyBackupEntry()
                onNodeWithTag("appearanceVault").assertDoesNotExist()
                onNodeWithTag("backupSchedule").assertDoesNotExist()
                enter("appearanceLogs")
                find("homeLogs").assertExists()
                enter("appearanceLogs")
                onNodeWithTag("homeLogs").assertDoesNotExist()
                enter("appearanceBackup")
                find("backupVault").assertIsDisplayed()
                verifyArchiveActions()
                find("backupSchedule").performScrollTo().assertIsOff().performClick()
                find("snapshotConfirm").assertIsNotEnabled()
                find("snapshotCancel").performClick()
                find("backupSchedule").assertIsOff()
                find("backupBack").assertHasClickAction()
                    .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription))
                    .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Text))
                find("librarySettings").assertIsSelected()
                find("libraryModules").assertIsDisplayed()
                enter("backupChoose")
                find("backupSelectionCancel").assertExists()
                find("libraryModules").assertIsNotEnabled()
                find("backupSelectionCancel").performClick()
                find("backupBack").assertExists()
                find("librarySettings").assertIsEnabled()
                runOnIdle { width = 1024.dp }
                find("categoryGames").assertIsDisplayed()
                find("librarySettings").assertIsSelected()
                find("backupSchedule").performScrollTo().assertIsOff()
                enter("backupVault")
                find("vaultLocation").performScrollTo().performTextInput("my-private-folder")
                find("categoryGames").assertIsNotEnabled()
                find("vaultBack").performClick()
                find("backupBack").assertExists()
                find("categoryGames").assertIsEnabled().performClick()
                find("categoryGames").assertIsSelected()
                onNodeWithTag("backupBack").assertDoesNotExist()
                find("librarySettings").performClick()
                find("homeArchiveLocation").performScrollTo().assertIsDisplayed()
                find("homeCopyPath").assertHasClickAction()
                verifyBackupEntry()
                enter("appearanceStorage")
                find("backupVersions").assertHasClickAction()
                onNodeWithTag("backupSchedule").assertDoesNotExist()
                find("backupBack").performClick()
                enter("appearanceBackup")
                verifyArchiveActions()
                val export = find("backupExport").performScrollTo().fetchSemanticsNode().boundsInRoot
                val choose = find("backupChoose").fetchSemanticsNode().boundsInRoot
                kotlin.test.assertTrue(choose.right < export.left && choose.center.y == export.center.y)
                enter("backupStorage")
                find("backupVersions").assertHasClickAction()
                find("backupBack").performClick()
                find("backupStorage").assertIsDisplayed()
                verifyArchiveActions()
                enter("backupBack")
                enter("appearanceManage")
                find("manageBack").assertIsDisplayed()
                find("librarySettings").assertIsSelected().performClick()
                find("appearanceServers").performScrollTo().performClick()
                find("serverBack").assertIsDisplayed()
                find("librarySettings").assertIsSelected()
            }
        } finally {
            library.close()
            directory.toFile().deleteRecursively()
        }
    }
}
