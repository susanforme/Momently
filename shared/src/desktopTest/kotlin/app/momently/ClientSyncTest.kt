package app.momently

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.momently.data.*
import app.momently.data.providers.OnlineMetadata
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class ClientSyncTest {
    private fun ComposeUiTest.ready(tag: String): SemanticsNodeInteraction {
        waitUntil(conditionDescription = tag, timeoutMillis = 15_000) {
            onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
        return onNodeWithTag(tag)
    }

    @Test fun switchScansLocalFolderAndSavesOnlyAfterExplicitSelection() {
        val dir = Files.createTempDirectory("client-review")
        val db = openMediaLibrary(dir.resolve("library.db"))
        val api = OnlineMetadata()
        try {
            val session = dir.resolve("games/010000000000ABCD/gui")
            Files.createDirectories(session)
            Files.writeString(session.resolve("metadata.json"), """{"title":"Sample","time_played":5400}""")
            val files = object : BackupFiles by NoDocuments, ClientReader {
                override suspend fun readClient(platform: PlatformSource, choose: Boolean, language: String): ClientScan {
                    assertEquals(PlatformSource.SWITCH, platform)
                    return scanDesktopProgress(platform, dir.toFile(), language)
                }
            }
            val snap = runBlocking { files.readClient(PlatformSource.SWITCH, false, "en") }.snapshots.single()
            val sources = EntrySources(db.enrichment, api, files)
            runDesktopComposeUiTest(1220, 930) {
                setContent {
                    CompositionLocalProvider(LocalSources provides sources) {
                        MomentlyTheme { StoreEntry(db.games) {} }
                    }
                }
                ready("storeEntry").performClick()
                fun scan() {
                    ready("clientOpen").performScrollTo().performClick()
                    ready("clientSelect").performClick()
                    ready("clientSWITCH").performClick()
                    ready("clientCheck").performClick()
                    ready("clientRows").performScrollToNode(hasTestTag("clientRow-" + snap.identity))
                    ready("clientConfirm").assertIsNotEnabled()
                    ready("clientRow-" + snap.identity).performClick()
                    ready("clientConfirm").assertIsEnabled()
                }
                scan()
                ready("clientCancel").performClick()
                waitForIdle()
                assertTrue(runBlocking { db.games.games.first() }.isEmpty())
                scan()
                ready("clientConfirm").performClick()
                ready("clientSaved").assertExists()
                assertEquals(90L, runBlocking { db.games.games.first() }.single().totalMinutes)
            }
        } finally {
            api.close()
            db.close()
            dir.toFile().deleteRecursively()
        }
    }

    @Test fun offlineTrophiesHideSecretsAndRemovingSnapshotPreservesTheGame() {
        val root = Files.createTempDirectory("trophy-ui")
        val db = openMediaLibrary(root.resolve("sample.db"))
        val progress = checkNotNull(db.enrichment.clientProgress)
        try {
            val snap = PlatformSnapshot(PlatformSource.PSN, "Playnite", "profile", "PS4:AAA", "Sample", listOf(
                PlatformAward("000", "Spoiler", false, hidden = true, tier = "Secret"),
                PlatformAward("001", "First point", true, tier = "Gold"),
            ), complete = true)
            val id = runBlocking { progress.confirm(progress.review(listOf(snap)), mapOf(snap.identity to null)).single() }
            runDesktopComposeUiTest(390, 844) {
                setContent {
                    CompositionLocalProvider(LocalShellCompact provides true) {
                        WithMetadata(db.enrichment, NoDocuments) {
                            val records = rememberClientRecords(id)
                            Column(Modifier.verticalScroll(rememberScrollState())) {
                                if (records.isNotEmpty()) ClientRecords(id, records, emptyList())
                            }
                        }
                    }
                }
                ready("clientAwardCount").assertExists()
                onNodeWithText("Spoiler", useUnmergedTree = true).assertDoesNotExist()
                onNodeWithText("Secret", useUnmergedTree = true).assertDoesNotExist()
                onNodeWithText("First point", useUnmergedTree = true).assertExists()
                ready("clientFilterLocked").performClick()
                onNodeWithText("First point", useUnmergedTree = true).assertDoesNotExist()
                ready("clientRemove").performScrollTo().performClick()
                assertEquals(1, runBlocking { progress.observe(id).first() }.size)
                ready("clientRemoveConfirm").performClick()
                waitUntil(timeoutMillis = 15_000) { onAllNodesWithTag("clientAwardCount").fetchSemanticsNodes().isEmpty() }
                assertEquals(id, runBlocking { db.games.games.first() }.single().id)
            }
        } finally {
            db.close()
            root.toFile().deleteRecursively()
        }
    }
}
