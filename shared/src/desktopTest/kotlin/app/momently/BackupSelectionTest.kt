package app.momently

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.momently.media.LibraryBackup
import app.momently.media.ManagedEntry
import app.momently.media.MediaKind
import app.momently.media.MediaRef
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class BackupSelectionTest {
    @Test
    fun selectedJsonKeepsCrossFilterChoicesAndLeavesCsvIndependent() = runComposeUiTest {
        val game = MediaRef(MediaKind.GAME, "one")
        val removed = MediaRef(MediaKind.MUSIC, "two")
        val selections = mutableListOf<Pair<Set<MediaRef>, Boolean>>()
        val saved = mutableListOf<Pair<String, ExportFormat>>()
        val backup = object : LibraryBackup {
            override suspend fun exportEntries() = listOf(
                ManagedEntry(game, "Night", false, setOf("solo")),
                ManagedEntry(MediaRef(MediaKind.GAME, "other"), "Day", false, emptySet()),
                ManagedEntry(MediaRef(MediaKind.MOVIE, "one"), "Solo", false, emptySet()),
                ManagedEntry(removed, "Song", false, emptySet(), trashedAt = 123L),
            )
            override suspend fun exportSelection(refs: Set<MediaRef>, includeArtwork: Boolean): String {
                selections.add(refs to includeArtwork)
                return "part"
            }
            override suspend fun exportCsv() = "active"
            override suspend fun exportJson(includeArtwork: Boolean) = error("Unexpected full export")
            override suspend fun preview(json: String) = error("Unexpected preview")
            override suspend fun restore(json: String) = error("Unexpected restore")
        }
        val files = object : BackupFiles, FontFiles by NoFontFiles {
            override suspend fun saveImage(bytes: ByteArray): Boolean = error("Unexpected image export")
            override suspend fun openImage() = error("Unexpected image picker")
            override suspend fun open() = error("Unexpected import")
            override suspend fun save(text: String, format: ExportFormat): Boolean {
                saved.add(text to format)
                return true
            }
        }
        setContent { MomentlyTheme { Box(Modifier.width(390.dp)) { BackupScreen(backup, files) {} } } }
        fun click(tag: String) {
            onNodeWithTag(tag).performScrollTo().performClick()
        }
        click("backupChoose")
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("backupKind-GAME").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("backupExport").assertDoesNotExist()
        onNodeWithTag("backupExportSelection").assertIsNotEnabled()
        click("backupKind-GAME")
        onNodeWithTag("backupSelectionQuery").performScrollTo().performTextInput("solo")
        click("backupSelectVisible")
        click("backupGroup-Trash")
        click("backupSelectVisible")
        click("backupGroup-Selected")
        onNodeWithTag("backupPick-GAME-one").assertIsOn()
        onNodeWithTag("backupPick-MUSIC-two").assertIsOn()
        click("backupArtwork")
        click("backupExportSelection")
        onNodeWithTag("backupNotice").assertExists()
        click("backupCsv")
        waitForIdle()
        assertEquals(listOf(setOf(game, removed) to true), selections)
        assertEquals(listOf("part" to ExportFormat.JSON, "active" to ExportFormat.CSV), saved)
        click("backupSelectionClear")
        onNodeWithTag("backupExportSelection").assertIsNotEnabled()
        click("backupSelectionCancel")
        onNodeWithTag("backupArtwork").assertIsOff()
        onNodeWithTag("backupExport").assertIsEnabled()
    }
}
