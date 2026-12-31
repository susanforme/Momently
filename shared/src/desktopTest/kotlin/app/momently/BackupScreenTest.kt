package app.momently

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.momently.media.FileMergePlan
import app.momently.media.FileMergeReview
import app.momently.media.VaultConflict
import app.momently.media.WorkKey
import app.momently.media.WorkMatch
import app.momently.media.WorkPair
import app.momently.media.ImportConflict
import app.momently.media.ImportEntry
import app.momently.media.MediaRef
import app.momently.media.MediaKind
import app.momently.media.BackupProtection
import app.momently.media.BackupSummary
import app.momently.media.ImportReview
import app.momently.media.LibraryBackup
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFalse

@OptIn(ExperimentalTestApi::class)
class BackupScreenTest {
    private class Document : BackupFiles, FontFiles by NoFontFiles {
        override suspend fun saveImage(bytes: ByteArray): Boolean = error("Unexpected image export")
        override suspend fun openImage(): ByteArray? = error("Unexpected image picker")
        var contents: String? = null
        var format: ExportFormat? = null
        var workbook: ByteArray? = null

        override suspend fun saveWorkbook(bytes: ByteArray): Boolean {
            workbook = bytes
            return true
        }

        override suspend fun save(text: String, format: ExportFormat): Boolean {
            contents = text
            this.format = format
            return true
        }

        override suspend fun open() = contents
    }

    private class Snapshot(val empty: Boolean) : LibraryBackup {
        val restored = mutableListOf<String>()
        private val summary = BackupSummary(2, 1, 3, 4, 12, canRestore = empty)

        override suspend fun exportCsv() = "title\r\n"
        override suspend fun exportJson(includeArtwork: Boolean) = """{"version":1}"""
        override suspend fun preview(json: String) = summary
        override suspend fun restore(json: String): BackupSummary {
            restored.add(json)
            return summary
        }
    }

    @Test
    fun fileMergeRequiresMatchingReviewAndAnExplicitDecisionForEveryConflict() = runComposeUiTest {
        val local = WorkKey(MediaKind.MOVIE, "Sea", "a", year = 2001)
        val incoming = local.copy(id = "b")
        val pairs = listOf(WorkPair(local, incoming, WorkMatch.LIKELY),
            WorkPair(local.copy(id = "c"), incoming, WorkMatch.POSSIBLE))
        val summary = BackupSummary(1, 0, 0, 0, 2, true)
        var committed = false
        val backup = object : LibraryBackup by Snapshot(empty = false) {
            override suspend fun review(json: String) = ImportReview(summary, 1, merge = {
                FileMergePlan(pairs) { matches ->
                    assertEquals(mapOf(MediaRef(MediaKind.MOVIE, "b") to MediaRef(MediaKind.MOVIE, "a")), matches)
                    FileMergeReview(emptyList(), listOf(VaultConflict("k", "Sea", "rating", "5", "6"))) { choices ->
                        assertEquals(mapOf("k" to true), choices)
                        committed = true
                        summary
                    }
                }
            }) { error("Unexpected append") }
        }
        val files = Document().apply { contents = "backup" }
        setContent { MomentlyTheme { Box(Modifier.width(340.dp)) { BackupScreen(backup, files) {} } } }
        fun tap(tag: String) = onNodeWithTag(tag).performScrollTo().performClick()
        tap("backupOpen")
        tap("backupMerge")
        onNodeWithTag("workPair-0").assertIsOff()
        tap("workPair-0")
        onNodeWithTag("workPair-1").assertIsNotEnabled()
        tap("workPairsReview")
        onNodeWithTag("backupMergeConfirm").assertIsNotEnabled()
        tap("vaultRemote-0")
        assertFalse(committed)
        tap("backupMergeConfirm")
        onNodeWithTag("backupResult").assertExists()
        assertTrue(committed)
    }

    @Test
    fun restoreRequiresConfirmationAndUsesReviewedContents() = runComposeUiTest {
        val backup = Snapshot(empty = true)
        val files = Document()
        setContent {
            MomentlyTheme {
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.width(340.dp)) { BackupScreen(backup, files) {} }
                }
            }
        }
        onNodeWithTag("backupExport").performScrollTo().performClick()
        waitForIdle()
        assertEquals(backup.exportJson(), files.contents)
        assertEquals(ExportFormat.JSON, files.format)
        onNodeWithTag("backupOpen").performScrollTo().performClick()
        onNodeWithTag("backupPreview").assertExists()
        onNodeWithTag("backupBack").performScrollTo().performClick()
        onNodeWithTag("backupOpen").performScrollTo().performClick()
        onNodeWithTag("backupPreview").assertExists()
        assertEquals(emptyList(), backup.restored)
        files.contents = """{"version":2}"""
        onNodeWithTag("backupConfirm").performScrollTo().performClick()
        onNodeWithTag("backupResult").assertExists()
        assertEquals(listOf(backup.exportJson()), backup.restored)
    }

    @Test
    fun compactModePickerRequiresConsentAndCancellingResetsProtection() = runComposeUiTest {
        val backup = object : LibraryBackup by Snapshot(empty = true) {
            override val protection = object : BackupProtection {
                override fun encrypted(text: String) = false
                override suspend fun encrypt(text: String, password: String) = error("Unexpected encryption")
                override suspend fun decrypt(text: String, password: String) = error("Unexpected decryption")
            }
        }
        val files = Document()
        val nav = DetailNavigation()
        setContent {
            CompositionLocalProvider(LocalShellCompact provides true, LocalDetailNavigation provides nav) {
                MomentlyTheme { Box(Modifier.width(340.dp)) { BackupScreen(backup, files) {} } }
            }
        }
        fun tap(tag: String) = onNodeWithTag(tag).performScrollTo().performClick()
        onNodeWithTag("backupModePassword").assertIsSelected()
        tap("backupModePlain")
        tap("backupExport")
        onNodeWithTag("backupPlainWarning").assertExists()
        onNodeWithTag("backupEncrypt").assertIsOff()
        assertFalse(nav.enabled)
        assertEquals(null, files.contents)
        tap("backupDismiss")
        onNodeWithTag("backupModePassword").assertIsSelected()
        assertTrue(nav.enabled)
        tap("backupModePlain")
        tap("backupExport")
        tap("backupProceed")
        waitForIdle()
        assertEquals(backup.exportJson(), files.contents)
        onNodeWithTag("backupModePassword").assertIsSelected()
        assertTrue(nav.enabled)
    }

    @Test
    fun spreadsheetActionWritesAWorkbookWithoutUsingTheTextPicker() = runComposeUiTest {
        val files = Document()
        val backup = Snapshot(empty = true)
        setContent { MomentlyTheme { BackupScreen(backup, files) {} } }
        onNodeWithTag("backupXlsx").performScrollTo().performClick()
        waitUntil(timeoutMillis = 10_000) { files.workbook != null }
        val bytes = checkNotNull(files.workbook)
        assertEquals("PK", bytes.decodeToString(0, 2))
        assertEquals(null, files.format)
        assertEquals(null, files.contents)
    }

    @Test
    fun plainTextOptOutIsExplicitAndNeverCarriesOverToTheNextExport() = runComposeUiTest {
        val base = Snapshot(empty = true)
        val backup = object : LibraryBackup by base {
            override val protection = object : BackupProtection {
                override fun encrypted(text: String) = false
                override suspend fun encrypt(text: String, password: String) = error("Unexpected encryption")
                override suspend fun decrypt(text: String, password: String) = error("Unexpected decryption")
            }
        }
        val files = Document()
        setContent { MomentlyTheme { BackupScreen(backup, files) {} } }
        fun click(tag: String) = onNodeWithTag(tag).performScrollTo().performClick()
        click("backupExport")
        onNodeWithTag("backupEncrypt").assertIsOn()
        click("backupEncrypt")
        onNodeWithTag("backupPlainWarning").assertExists()
        assertEquals(null, files.contents)
        click("backupProceed")
        waitForIdle()
        assertEquals(backup.exportJson(), files.contents)
        click("backupExport")
        onNodeWithTag("backupEncrypt").assertIsOn()
        onNodeWithTag("backupProceed").assertIsNotEnabled()
        click("backupDismiss")
        onNodeWithTag("backupExport").assertIsEnabled()
    }

    @Test
    fun csvUsesItsOwnDocumentTypeWithoutEnteringRestore() = runComposeUiTest {
        val backup = Snapshot(empty = false)
        val files = Document()
        setContent { MomentlyTheme { BackupScreen(backup, files) {} } }
        onNodeWithTag("backupArtwork").performClick()
        onNodeWithTag("backupCsv").performScrollTo().performClick()
        waitForIdle()
        assertEquals(ExportFormat.CSV, files.format)
        assertEquals("csv", files.format?.extension)
        assertEquals("text/csv", files.format?.mimeType)
        assertEquals(backup.exportCsv(), files.contents)
        onNodeWithTag("backupNotice").assertExists()
        onNodeWithTag("backupPreview").assertDoesNotExist()
        assertEquals(emptyList(), backup.restored)
    }

    @Test
    fun appendUsesOnlyTheReviewedEntriesAndRequiresASeparateConfirmation() = runComposeUiTest {
        val base = Snapshot(empty = false)
        val backup = object : LibraryBackup by base {
            override suspend fun review(json: String) = ImportReview(BackupSummary(1, 0, 0, 0, 0, true), 3) {
                base.restore(json)
            }
        }
        val files = Document().apply { contents = "reviewed" }
        setContent { MomentlyTheme { BackupScreen(backup, files) {} } }
        onNodeWithTag("backupOpen").performScrollTo().performClick()
        onNodeWithTag("backupBack").performScrollTo().performClick()
        assertEquals(emptyList(), base.restored)
        onNodeWithTag("backupOpen").performScrollTo().performClick()
        files.contents = "changed"
        onNodeWithTag("backupConfirm").performScrollTo().performClick()
        onNodeWithTag("backupResult").assertExists()
        assertEquals(listOf("reviewed"), base.restored)
    }

    @Test
    fun selectionRequiresAnotherPreviewAndCannotIncludeAConflict() = runComposeUiTest {
        val base = Snapshot(empty = false)
        val one = ImportEntry(MediaRef(MediaKind.MOVIE, "one"), "Same", "2000", false, ImportConflict.ENTRY)
        val two = ImportEntry(MediaRef(MediaKind.GAME, "two"), "Game", "PC", true, null)
        val summary = BackupSummary(0, 1, 0, 0, 0, true)
        val backup = object : LibraryBackup by base {
            override suspend fun review(json: String) = ImportReview(summary, 1, listOf(one, two), { selection ->
                assertEquals(setOf(two.ref), selection)
                ImportReview(summary, 0, listOf(two)) { base.restore("chosen") }
            }) { base.restore("all") }
        }
        setContent { MomentlyTheme { Box(Modifier.width(340.dp)) {
            BackupScreen(backup, Document().apply { contents = "file" }) {}
        } } }
        fun tap(tag: String) = onNodeWithTag(tag).performScrollTo().performClick()
        tap("backupOpen")
        tap("importInspect")
        onNodeWithTag("importPick-one").assertIsNotEnabled()
        onNodeWithTag("importReviewSelection").assertIsNotEnabled()
        tap("importPick-two")
        tap("importConflicts")
        onNodeWithTag("importPick-two").assertDoesNotExist()
        onNodeWithTag("backupConfirm").assertDoesNotExist()
        tap("importReviewSelection")
        onNodeWithTag("importPartial").assertExists()
        assertEquals(emptyList(), base.restored)
        tap("backupBack")
        onNodeWithTag("importPartial").assertDoesNotExist()
        tap("importInspect")
        tap("importAddVisible")
        tap("importReviewSelection")
        tap("backupConfirm")
        assertEquals(listOf("chosen"), base.restored)
    }

    @Test
    fun populatedLibraryAllowsPreviewOnly() = runComposeUiTest {
        val backup = Snapshot(empty = false)
        val files = Document().apply { contents = "{}" }
        setContent { MomentlyTheme { BackupScreen(backup, files) {} } }
        onNodeWithTag("backupOpen").performScrollTo().performClick()
        onNodeWithTag("backupPreview").assertExists()
        onNodeWithTag("backupBlocked").assertExists()
        onNodeWithTag("backupConfirm").assertDoesNotExist()
        assertEquals(emptyList(), backup.restored)
    }
}
