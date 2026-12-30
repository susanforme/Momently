package app.momently

import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.media.*
import kotlin.test.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class DeviceWatchSettingsTest {
    private class Store : BackupVault, DeviceWatch {
        val target = VaultDestination(VaultTarget.GITHUB, "person/private", true)
        var allowed = false
        var checks = 0
        var backups = 0
        var failure: Exception? = null
        var backupFailure: Exception? = null
        var unreadable = false
        val calls = mutableListOf<String>()
        override val absoluteDirectories = true
        override suspend fun savedDestination() = target
        override suspend fun watchDestination(destination: VaultDestination?) {
            if (destination != null) assertSame(target, destination)
            allowed = destination != null
        }
        override suspend fun watchStatus(): DeviceWatchStatus {
            check(!unreadable)
            return DeviceWatchStatus(allowed, allowed && checks > 0)
        }
        override suspend fun checkSavedSync() {
            if (allowed) {
                calls += "check"
                checks++
                failure?.let { throw it }
            }
        }
        override suspend fun status() = VaultSchedule(1)
        override suspend fun runIfDue() {
            calls += "backup"
            backups++
            backupFailure?.let { throw it }
        }
        override suspend fun schedule(settings: VaultSettings, hours: Int): Unit = error("Unexpected schedule")
        override suspend fun syncSaved(destination: VaultDestination): VaultReview = error("Unexpected sync")
        override suspend fun sync(settings: VaultSettings): VaultReview = error("Unexpected sync")
        override suspend fun backup(settings: VaultSettings): VaultVersion = error("Unexpected backup")
        override suspend fun history(settings: VaultSettings): List<VaultVersion> = error("Unexpected history")
        override suspend fun restore(settings: VaultSettings, version: VaultVersion): ImportReview = error("Unexpected restore")
        override suspend fun recover(settings: VaultSettings, version: VaultVersion): VaultRecovery = error("Unexpected recovery")
    }

    @Test fun checkingRequiresConfirmationForTheSavedDestinationAndCanBeRevoked() = runComposeUiTest {
        val store = Store()
        setContent { MomentlyTheme { VaultScreen(store, {}, {}) } }
        fun await(tag: String): SemanticsNodeInteraction {
            waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
            }
            return onNodeWithTag(tag)
        }
        fun click(tag: String) = await(tag).performScrollTo().performClick()
        click("watchToggle")
        await("vaultQuestion").assertTextContains("person/private", substring = true)
        click("vaultCancel")
        runOnIdle { assertFalse(store.allowed); assertEquals(0, store.checks) }
        click("watchToggle")
        click("vaultConfirm")
        await("watchChanged").assertExists()
        runOnIdle { assertTrue(store.allowed); assertEquals(1, store.checks) }
        click("watchToggle")
        waitUntil(conditionDescription = "revoke checks", timeoutMillis = 10_000) { !store.allowed }
        await("watchToggle").assertIsEnabled()
        onNodeWithTag("watchChanged").assertDoesNotExist()
        runOnIdle { assertEquals(0, store.backups) }
    }

    @Test fun unreadableStatusStillAllowsRevocation() = runComposeUiTest {
        val store = Store().apply { allowed = true; unreadable = true }
        setContent { MomentlyTheme { VaultScreen(store, {}, {}) } }
        waitUntil(conditionDescription = "stop checks", timeoutMillis = 10_000) {
            onAllNodesWithTag("watchToggle").fetchSemanticsNodes().isNotEmpty()
        }
        onNodeWithTag("watchToggle").performScrollTo().performClick()
        waitUntil(conditionDescription = "revoked", timeoutMillis = 10_000) { !store.allowed }
        runOnIdle { assertEquals(0, store.checks) }
    }

    @Test fun backgroundChecksRespectBackupPriorityAndCancellation() = runBlocking {
        val store = Store()
        store.runScheduledChecks()
        assertEquals(0, store.checks)
        assertEquals(1, store.backups)
        store.watchDestination(store.target)
        store.failure = IllegalStateException("storage unavailable")
        store.runScheduledChecks()
        assertEquals(1, store.checks)
        assertEquals(2, store.backups)
        assertEquals(listOf("backup", "backup", "check"), store.calls)

        val failed = IllegalStateException("backup failed")
        store.backupFailure = failed
        assertSame(failed, assertFailsWith<IllegalStateException> { store.runScheduledChecks() })
        assertEquals(2, store.checks)
        store.failure = CancellationException("expired during check")
        assertFailsWith<CancellationException> { store.runScheduledChecks() }
        assertEquals(4, store.backups)
        assertEquals(3, store.checks)
        store.backupFailure = CancellationException("expired during backup")
        assertFailsWith<CancellationException> { store.runScheduledChecks() }
        assertEquals(5, store.backups)
        assertEquals(3, store.checks)
    }
}
