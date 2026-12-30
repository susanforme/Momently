package app.momently

import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class SettingsMaintenanceTest {
    @Test fun reviewedResetIsReversibleAndNeverRestoresPreviouslyTrashedOrTouchesLaterItems() {
        val dir = Files.createTempDirectory("momently-reset-test")
        val db = openMediaLibrary(dir.resolve("test.db"))
        fun add(name: String) = runBlocking { db.movies.addMovie(name, null, null, null) }
        fun removed() = runBlocking { db.management.entries.first().filter { it.trashed }.map { it.ref.id }.toSet() }
        try {
            val old = add("Old")
            runBlocking { db.management.trash(setOf(MediaRef(MediaKind.MOVIE, old))) }
            val current = add("Current")
            runDesktopComposeUiTest(390, 844) {
                setContent { MomentlyTheme { SettingsMaintenance(true, db.enrichment, db.management) {} } }
                fun click(tag: String) {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithTag(tag).performClick()
                }
                click("archiveReset")
                click("archiveResetCancel")
                assertEquals(setOf(old), removed())
                click("archiveReset")
                waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("archiveResetConfirm").fetchSemanticsNodes().isNotEmpty() }
                add("Added after preview")
                click("archiveResetConfirm")
                waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("archiveUndo").fetchSemanticsNodes().isNotEmpty() }
                assertEquals(setOf(old, current), removed())
                click("archiveUndo")
                waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("archiveUndo").fetchSemanticsNodes().isEmpty() }
                assertEquals(setOf(old), removed())
            }
        } finally {
            db.close()
            dir.toFile().deleteRecursively()
        }
    }
}
