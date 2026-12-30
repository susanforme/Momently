package app.momently

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.momently.data.openMediaLibrary
import app.momently.media.GameDraft
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class LibraryBackupFlowTest {
    private class Document : BackupFiles, FontFiles by NoFontFiles {
        override suspend fun saveImage(bytes: ByteArray): Boolean = error("Unexpected image export")
        override suspend fun openImage(): ByteArray? = error("Unexpected image picker")
        var json: String? = null
        override suspend fun save(text: String, format: ExportFormat): Boolean {
            this.json = text
            return true
        }
        override suspend fun open() = json
    }

    @Test
    fun restoreAnExportedGameToAnotherLibrary() {
        val folder = Files.createTempDirectory("momently-backup-flow")
        try {
            val source = openMediaLibrary(folder.resolve("source.db"))
            try {
                val target = openMediaLibrary(folder.resolve("empty.db"))
                try {
                    val title = "Midnight Valley"
                    val gameId = runBlocking { source.games.saveGame(null, GameDraft(title, platform = "PC")) }
                    val files = Document()
                    val active = mutableStateOf(source)
                    runComposeUiTest {
                        setContent {
                            Box(Modifier.fillMaxSize()) {
                                Box(Modifier.width(320.dp)) {
                                    key(active.value) { App(active.value, files) }
                                }
                            }
                        }

                        fun awaitTag(tag: String) {
                            waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                                onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                            }
                        }

                        fun openBackup() {
                            awaitTag("librarySettings")
                            onNodeWithTag("librarySettings").performClick()
                            awaitTag("appearanceBackup")
                            onNodeWithTag("appearanceBackup").performScrollTo().performClick()
                        }

                        val password = "  Winter test phrase  "
                        fun enter(tag: String, value: String) {
                            awaitTag(tag)
                            onNodeWithTag(tag).performScrollTo().performTextInput(value)
                        }
                        openBackup()
                        onNodeWithTag("backupExport").performScrollTo().performClick()
                        awaitTag("backupEncrypt")
                        onNodeWithTag("backupEncrypt").assertIsOn()
                        enter("backupPassword", password)
                        onNodeWithTag("backupProceed").assertIsNotEnabled()
                        enter("backupRepeat", password)
                        onNodeWithTag("backupProceed").performScrollTo().performClick()
                        waitUntil(timeoutMillis = 30_000) {
                            onAllNodes(hasTestTag("backupExport") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
                        }
                        assertFalse(files.json.isNullOrBlank())
                        val envelope = checkNotNull(files.json)
                        assertTrue(checkNotNull(source.backup.protection).encrypted(envelope))
                        assertFalse(title in envelope || password in envelope)

                        // Recreate the whole application on a distinct, empty SQLite database.
                        runOnIdle { active.value = target }
                        openBackup()
                        onNodeWithTag("backupOpen").performScrollTo().performClick()
                        enter("backupPassword", "different phrase")
                        onNodeWithTag("backupProceed").performScrollTo().performClick()
                        awaitTag("backupUnlockFailed")
                        onNodeWithTag("backupPreview").assertDoesNotExist()
                        onNodeWithTag("backupProceed").assertIsNotEnabled()
                        files.json = null // Retry uses the original, in-memory envelope.
                        enter("backupPassword", password)
                        onNodeWithTag("backupProceed").performScrollTo().performClick()
                        awaitTag("backupPreview")
                        assertTrue(runBlocking { target.games.games.first().isEmpty() })
                        onNodeWithTag("backupConfirm").performScrollTo().performClick()
                        awaitTag("backupResult")
                        onNodeWithTag("backupBack").performScrollTo().performClick()
                        awaitTag("appearanceTitle")
                        onNodeWithTag("libraryModules").performClick()

                        awaitTag("categoryGames")
                        onNodeWithTag("categoryGames").performClick()
                        awaitTag("entry-$gameId")
                        onNodeWithText(title).assertIsDisplayed()
                        assertEquals(gameId, runBlocking { target.games.games.first().single().id })
                    }
                } finally {
                    target.close()
                }
            } finally {
                source.close()
            }
        } finally {
            folder.toFile().deleteRecursively()
        }
    }
}
