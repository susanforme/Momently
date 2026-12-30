package app.momently

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.momently.media.*
import kotlin.test.*
import kotlinx.coroutines.CompletableDeferred

@OptIn(ExperimentalTestApi::class)
class VaultScreenTest {
    private class Store : BackupVault, LibraryBackup {
        override val vault: BackupVault get() = this
        override val absoluteDirectories = true
        var snapshot: VaultSettings? = null
        var restored = false
        var recovered: Set<String>? = null
        var recoverable = listOf(
            VaultConflict("a", "River", "rating", "7.5", "8.5", MediaKind.GAME),
            VaultConflict("b", "Moon", "favorite", "1", "0", MediaKind.SERIES),
            VaultConflict("c", "Sun", "review", "Local review", "", MediaKind.MOVIE),
        )
        var applied: Set<String>? = null
        var stale = false
        var interval = 0
        var keep: Int? = null
        var scheduled: VaultSettings? = null
        var failStatus = false
        val callbacks = mutableListOf<Int>()
        var syncCalls = 0
        var savedReads = 0
        var savedCalls = 0
        var saved = VaultDestination(VaultTarget.GITHUB, "person/saved", true)
        private val version = VaultVersion("one", 1700000000000, 7, true)
        private val summary = BackupSummary(1, 2, 3, 4, 5, true)
        override suspend fun backup(settings: VaultSettings): VaultVersion {
            snapshot = settings
            return version
        }
        override suspend fun history(settings: VaultSettings) = listOf(version)
        override suspend fun restore(settings: VaultSettings, version: VaultVersion): ImportReview {
            assertEquals(this.version, version)
            return ImportReview(summary) { restored = true; summary }
        }
        override suspend fun recover(settings: VaultSettings, version: VaultVersion): VaultRecovery {
            assertEquals(this.version, version)
            return VaultRecovery(recoverable) {
                if (stale) throw VaultChanged()
                recovered = it
            }
        }
        override suspend fun sync(settings: VaultSettings): VaultReview {
            syncCalls++
            return comparison()
        }
        override suspend fun savedDestination(): VaultDestination {
            savedReads++
            return saved
        }
        override suspend fun syncSaved(destination: VaultDestination): VaultReview {
            if (destination !== saved) throw VaultChanged()
            savedCalls++
            return comparison()
        }
        private fun comparison(): VaultReview {
            return VaultReview(1, 1,
                listOf(VaultConflict("a", "Sun", "note", "One", "Two"),
                    VaultConflict("b", "Moon", "favorite", "1", "0")),
                listOf(VaultChange("Water", "title", "Old", "New", true),
                    VaultChange("Fire", "rating", "7.5", "6", false)),
            ) {
                if (stale) throw VaultChanged()
                applied = it
            }
        }
        override suspend fun schedule(settings: VaultSettings, hours: Int) {
            scheduled = settings.takeIf { hours > 0 }
            interval = hours
        }
        override suspend fun scheduleLocal(settings: VaultSettings, hours: Int, keepRecent: Int) {
            check(interval == 0)
            schedule(settings, hours)
            keep = keepRecent
        }
        override suspend fun updateLocalSchedule(expected: VaultSchedule, hours: Int, keepRecent: Int) {
            assertEquals(status(), expected)
            interval = hours
            keep = keepRecent
        }
        override suspend fun status(): VaultSchedule {
            check(!failStatus)
            return VaultSchedule(interval, keepRecent = keep.takeIf { interval > 0 })
        }
        override suspend fun runIfDue() = Unit
        override suspend fun exportJson(includeArtwork: Boolean): String = error("Unexpected JSON")
        override suspend fun exportCsv(): String = error("Unexpected CSV")
        override suspend fun preview(json: String): BackupSummary = error("Unexpected JSON")
        override suspend fun restore(json: String): BackupSummary = error("Unexpected JSON")
    }

    private fun ComposeUiTest.await(tag: String): SemanticsNodeInteraction {
        waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
            onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
        return onNodeWithTag(tag)
    }
    private fun ComposeUiTest.click(tag: String) = await(tag).performScrollTo().performClick()
    // Conflict rows sit in a lazy list nested in the scrollable preview.
    private fun ComposeUiTest.choose(tag: String) =
        await(tag).performSemanticsAction(SemanticsActions.OnClick).assertIsSelected()
    private fun ComposeUiTest.applyChanges() = await("vaultApply").assertIsEnabled().performScrollTo().performClick()
    private fun ComposeUiTest.input(tag: String, text: String) = await(tag).performScrollTo().performTextInput(text)
    private fun ComposeUiTest.open(store: Store) {
        setContent {
            CompositionLocalProvider(LocalVaultSchedule provides { store.callbacks.add(it.hours) }) {
                MomentlyTheme { Box(Modifier.width(320.dp)) { BackupScreen(store, NoDocuments) {} } }
            }
        }
        click("backupVault")
    }

    @Test
    fun backupSwitchNeedsAnEncryptedLocalPlanAndExplicitConsentToStop() = runComposeUiTest {
        val store = Store()
        setContent {
            CompositionLocalProvider(LocalVaultSchedule provides { store.callbacks.add(it.hours) }) {
                MomentlyTheme { Box(Modifier.width(390.dp)) { BackupScreen(store, NoDocuments) {} } }
            }
        }
        await("backupSchedule").assertIsOff()
        await("snapshotKeep-7").assertIsSelected().assertIsNotEnabled()
        val toggle = await("backupSchedule").fetchSemanticsNode().boundsInRoot
        val period = await("snapshotPeriod-24").fetchSemanticsNode().boundsInRoot
        val copies = await("snapshotKeep-7").fetchSemanticsNode().boundsInRoot
        assertTrue(toggle.bottom < period.top && period.bottom < copies.top)
        click("backupSchedule")
        await("snapshotConfirm").assertIsNotEnabled()
        input("snapshotPassword", "local-only-test")
        input("snapshotRepeat", "local-only-test")
        click("snapshotHours")
        click("snapshotHours-6")
        assertEquals(0, store.interval)
        await("snapshotConfirm").performClick()
        waitUntil(timeoutMillis = 10_000) {
            onAllNodes(hasTestTag("backupSchedule") and isOn()).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(6, store.interval)
        val plan = assertNotNull(store.scheduled)
        assertEquals(VaultTarget.LOCAL, plan.target)
        assertTrue(plan.encrypted)
        assertEquals("local-only-test", plan.password)
        assertEquals(7, store.keep)
        click("snapshotKeep-14")
        await("snapshotCancel").performClick()
        assertEquals(7, store.keep)
        click("snapshotKeep-14")
        await("snapshotConfirm").performClick()
        waitUntil(timeoutMillis = 10_000) {
            onAllNodes(hasTestTag("snapshotKeep-14") and isSelected()).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(14, store.keep)
        click("snapshotPeriod-720")
        assertEquals(6, store.interval)
        await("snapshotConfirm").performClick()
        waitUntil(timeoutMillis = 10_000) {
            onAllNodes(hasTestTag("snapshotPeriod-720") and isSelected()).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(720, store.interval)
        click("backupSchedule")
        await("snapshotCancel").performClick()
        assertEquals(720, store.interval)
        click("backupSchedule")
        await("snapshotConfirm").performClick()
        waitUntil(timeoutMillis = 10_000) {
            onAllNodes(hasTestTag("backupSchedule") and isOff()).fetchSemanticsNodes().isNotEmpty()
        }
        assertNull(store.scheduled)
        assertEquals(listOf(6, 6, 720, 0), store.callbacks)
        assertEquals(0, store.savedReads)
    }

    @Test
    fun unknownScheduleDoesNotShowAFalseOffStateOrReadSavedCredentials() = runComposeUiTest {
        val store = Store().apply { interval = 24; failStatus = true }
        setContent { MomentlyTheme { BackupScreen(store, NoDocuments) {} } }
        await("backupScheduleRetry")
        onNodeWithTag("backupSchedule").assertDoesNotExist()
        runOnIdle { store.failStatus = false }
        click("backupScheduleRetry")
        await("backupSchedule").assertIsOn()
        assertEquals(0, store.savedReads)
        assertEquals(24, store.interval)
    }

    @Test
    fun disablingBeatsAnOutstandingStartupReadAndStopsTheForegroundTimer() = runComposeUiTest {
        val saved = CompletableDeferred<VaultSchedule>()
        val store = Store()
        var checks = 0
        val delayed = object : BackupVault by store {
            override suspend fun status() = saved.await()
            override suspend fun runIfDue() { checks++ }
        }
        lateinit var update: (VaultSchedule) -> Unit
        setContent {
            CompositionLocalProvider(LocalVaultSchedule provides { store.callbacks.add(it.hours) }) {
                update = rememberVaultTimer(delayed)
            }
        }
        runOnIdle {
            update(VaultSchedule(0))
            saved.complete(VaultSchedule(1))
        }
        mainClock.advanceTimeBy(61_000)
        runOnIdle {
            assertEquals(listOf(0), store.callbacks)
            assertEquals(0, checks)
        }
    }

    @Test
    fun snapshotAndRestoreAreSeparateConsentsAndSwitchingTargetsDropsInputs() = runComposeUiTest {
        val store = Store()
        open(store)
        click("vaultTarget-GITHUB")
        input("vaultLocation", "person/private")
        input("vaultToken", "one-time-test")
        input("vaultPassword", "  exact spaces  ")
        await("vaultSnapshot").assertIsNotEnabled()
        input("vaultRepeat", "  exact spaces  ")
        click("vaultArtwork")
        click("vaultSnapshot")
        await("vaultQuestion").assertTextContains("person/private", substring = true)
        assertNull(store.snapshot)
        click("vaultConfirm")
        await("vaultNotice")
        with(assertNotNull(store.snapshot)) {
            assertEquals(VaultTarget.GITHUB, target)
            assertEquals("person/private", location)
            assertEquals("  exact spaces  ", password)
            assertTrue(artwork && encrypted)
        }
        click("vaultTarget-WEBDAV")
        input("vaultLocation", "https://dav.example/library/")
        input("vaultUsername", "test")
        click("vaultEncrypt")
        await("vaultHistory").assertIsNotEnabled()
        input("vaultToken", "test-only")
        click("vaultHistory")
        click("vaultVersion-one")
        await("backupPreview")
        assertFalse(store.restored)
        click("backupConfirm")
        await("backupResult")
        assertTrue(store.restored)
    }

    @Test
    fun reviewShowsBothDirectionsAndRequiresEveryChoiceAgainAfterAStaleConfirmation() = runComposeUiTest {
        val store = Store()
        open(store)
        click("vaultEncrypt")
        click("vaultSync")
        await("vaultIncoming")
        await("vaultOutgoing")
        await("vaultApply").assertIsNotEnabled()
        choose("vaultRemote-0")
        click("vaultSkip")
        assertNull(store.applied)
        click("vaultSync")
        choose("vaultRemote-0")
        await("vaultApply").assertIsNotEnabled()
        choose("vaultLocal-1")
        applyChanges()
        click("vaultCancel")
        assertNull(store.applied)
        store.stale = true
        applyChanges()
        click("vaultConfirm")
        await("vaultNotice")
        assertNull(store.applied)
        onNodeWithTag("vaultApply").assertDoesNotExist()
        store.stale = false
        click("vaultSync")
        await("vaultApply").assertIsNotEnabled()
        choose("vaultLocal-0")
        choose("vaultRemote-1")
        applyChanges()
        click("vaultConfirm")
        await("vaultNotice")
        assertEquals(setOf("b"), store.applied)
        assertEquals(3, store.syncCalls)
    }

    @Test
    fun scheduledSyncUsesOnlyTheConfirmedSavedLocationAndStillNeedsReview() = runComposeUiTest {
        val store = Store().apply { interval = 6 }
        open(store)
        input("vaultLocation", "unrelated-folder")
        await("vaultSync").assertIsNotEnabled()
        assertEquals(0, store.savedReads)
        click("vaultSyncSaved")
        await("vaultQuestion").assertTextContains("person/saved", substring = true)
            .assert(!hasText("unrelated-folder", substring = true))
        click("vaultCancel")
        assertEquals(0, store.savedCalls)
        click("vaultSyncSaved")
        click("vaultConfirm")
        await("vaultSyncLocation").assertTextContains("person/saved", substring = true)
        click("vaultSkip")
        await("vaultLocation").assertTextContains("unrelated-folder")
        assertNull(store.applied)

        click("vaultSyncSaved")
        click("vaultConfirm")
        choose("vaultLocal-0")
        choose("vaultRemote-1")
        applyChanges()
        await("vaultQuestion").assertTextContains("person/saved", substring = true)
            .assert(!hasText("unrelated-folder", substring = true))
        assertNull(store.applied)
        click("vaultConfirm")
        await("vaultNotice")
        assertEquals(setOf("b"), store.applied)
        assertEquals(2, store.savedCalls)
        assertEquals(0, store.syncCalls)
    }

    @Test
    fun changedScheduledDestinationRequiresFreshConsentAndDoesNotFallbackToTheForm() = runComposeUiTest {
        val store = Store().apply { interval = 1 }
        open(store)
        click("vaultSyncSaved")
        await("vaultQuestion").assertTextContains("person/saved", substring = true)
        store.saved = VaultDestination(VaultTarget.LOCAL, "another", false)
        click("vaultConfirm")
        await("vaultNotice")
        onNodeWithTag("vaultApply").assertDoesNotExist()
        click("vaultSyncSaved")
        await("vaultQuestion").assertTextContains("another", substring = true)
        click("vaultCancel")
        assertEquals(0, store.savedCalls)
        assertEquals(0, store.syncCalls)
    }

    private fun ComposeUiTest.selectField(index: Int): SemanticsNodeInteraction {
        val tag = "vaultField-$index"
        await("vaultRecoveryFields").performScrollToNode(hasTestTag(tag))
        return await(tag).assertIsOff().performSemanticsAction(SemanticsActions.OnClick).assertIsOn()
    }

    @Test
    fun versionRecoveryWritesOnlyExplicitChoicesAndCancelReturnsToHistory() = runComposeUiTest {
        val store = Store()
        open(store)
        click("vaultEncrypt")
        click("vaultHistory")
        click("vaultRecover-one")
        await("vaultRecoverSelected").assertIsNotEnabled()
        selectField(0).assertTextContains("7.5", substring = true).assertTextContains("8.5", substring = true)
        await("vaultBack").performClick()
        await("vaultVersion-one")
        assertNull(store.recovered)
        click("vaultRecover-one")
        await("vaultRecoverSelected").assertIsNotEnabled()
        selectField(0)
        selectField(2).assertTextContains("Local review", substring = true)
        await("vaultRecoverSelected").performClick()
        await("vaultQuestion").assertTextContains("2", substring = true)
        click("vaultCancel")
        assertNull(store.recovered)
        await("vaultRecoverSelected").performClick()
        click("vaultConfirm")
        await("vaultNotice")
        await("vaultVersion-one")
        assertEquals(setOf("a", "c"), store.recovered)
        assertFalse(store.restored)
        assertEquals(0, store.syncCalls)
        assertEquals(0, store.savedCalls)
    }

    @Test
    fun shortViewportCanSelectFieldsAndReachConfirmationWithoutLosingTheBackAction() = runComposeUiTest {
        val store = Store()
        setContent {
            MomentlyTheme {
                Box(Modifier.width(360.dp).height(224.dp)) { VaultScreen(store, {}, {}) }
            }
        }
        click("vaultEncrypt")
        click("vaultHistory")
        click("vaultRecover-one")
        val list = await("vaultRecoveryFields").assertIsDisplayed()
        list.performScrollToNode(hasTestTag("vaultField-0"))
        await("vaultField-0").assertIsDisplayed().performTouchInput { click() }.assertIsOn()
        list.performScrollToNode(hasTestTag("vaultRecoverSelected"))
        await("vaultRecoverSelected").performScrollTo().assertIsDisplayed().assertIsEnabled()
            .requestFocus().performKeyInput { pressKey(Key.Enter) }
        await("vaultQuestion")
        click("vaultCancel")
        await("vaultBack").assertIsDisplayed().requestFocus().performKeyInput { pressKey(Key.Escape) }
        await("vaultVersion-one")
        assertNull(store.recovered)
    }

    @Test
    fun stalePersonalRecoveryDropsChoicesAndEmptyComparisonCannotWrite() = runComposeUiTest {
        val store = Store().apply { stale = true }
        open(store)
        click("vaultEncrypt")
        click("vaultHistory")
        click("vaultRecover-one")
        selectField(1)
        await("vaultRecoverSelected").performClick()
        click("vaultConfirm")
        await("vaultNotice")
        assertNull(store.recovered)
        store.recoverable = emptyList()
        click("vaultRecover-one")
        await("vaultRecoveryEmpty")
        onNodeWithTag("vaultRecoverSelected").assertDoesNotExist()
        await("vaultBack").performClick()
        await("vaultVersion-one")
    }

    @Test
    fun changingAnIntervalDoesNotEnableOrStopAnythingWithoutConsent() = runComposeUiTest {
        val store = Store()
        open(store)
        click("vaultEncrypt")
        onNodeWithTag("vaultSyncSaved").assertDoesNotExist()
        click("vaultHours")
        click("vaultHours-6")
        click("vaultEnable")
        click("vaultCancel")
        assertEquals(0, store.interval)
        click("vaultEnable")
        click("vaultConfirm")
        await("vaultDisable")
        assertEquals(6, store.interval)
        assertEquals(listOf(6), store.callbacks)
        click("vaultTarget-GITHUB")
        click("vaultDisable")
        click("vaultConfirm")
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("vaultDisable").fetchSemanticsNodes().isEmpty() }
        assertEquals(0, store.interval)
        onNodeWithTag("vaultSyncSaved").assertDoesNotExist()
        assertNull(store.snapshot)
        assertEquals(0, store.syncCalls)
        assertEquals(listOf(6, 0), store.callbacks)
    }
}
