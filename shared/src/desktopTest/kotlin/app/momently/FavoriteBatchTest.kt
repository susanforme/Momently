package app.momently

import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.data.servers.openServers
import app.momently.media.*
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.*
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class FavoriteBatchTest {
    private val profile = ServerProfile("home", ServerKind.EMBY, "Home", "https://example.org", "server", "id", "user")
    private fun row(id: String, local: Boolean = false) = ServerBinding(
        profile.id, "library", id, MediaRef(MediaKind.MOVIE, id), id, id, local, null, true, 500,
    )

    private class Fixture(private val account: ServerProfile) {
        val reads = mutableListOf<String>()
        val writes = mutableListOf<Pair<String, SyncDirection>>()
        var modify: (FavoriteReview) -> FavoriteReview = { it }
        var afterWrite: () -> Unit = {}
        private var last: FavoriteReview? = null

        fun batch(vararg rows: ServerBinding) = FavoriteBatch(account, rows.toList(), { owner, row ->
            assertEquals(account, owner)
            reads += row.remoteId
            modify(FavoriteReview(row, row.remoteId != "equal" && !row.localFavorite, true, 500, 4))
                .also { last = it }
        }, { owner, review, direction ->
            assertEquals(account, owner)
            // A stale object with equal values must not be used for confirmation.
            assertSame(last, review)
            last = null
            writes += review.binding.remoteId to direction
            afterWrite()
        })
    }

    @Test
    fun onlyDifferencesAreSelectableAndOnlyFreshObjectsAreWrittenOnce() = runBlocking {
        val api = Fixture(profile.copy(kind = ServerKind.JELLYFIN))
        val batch = api.batch(row("first"), row("equal"), row("last", true), row("skip"))
        assertTrue(api.reads.isEmpty())
        batch.scan()
        assertEquals(4, batch.checked)
        assertEquals(listOf("first", "last", "skip"), batch.differences.map { it.binding.remoteId })
        batch.ask()
        batch.confirm()
        assertTrue(api.writes.isEmpty())
        val (first, last, skip) = batch.differences
        batch.choose(first.copy(), SyncDirection.PULL)
        assertEquals(0, batch.count)
        batch.choose(first, SyncDirection.PULL)
        batch.choose(last, SyncDirection.PUSH)
        batch.choose(skip, SyncDirection.PULL)
        batch.choose(skip, null)
        batch.ask()
        assertEquals(1, batch.pushes)
        batch.choose(last, null)
        batch.confirm()
        batch.ask()
        batch.confirm()
        assertEquals(FavoriteStage.Complete, batch.stage)
        assertEquals(2, batch.applied)
        assertEquals(listOf("first", "equal", "last", "skip", "first", "last"), api.reads)
        assertEquals(listOf("first" to SyncDirection.PULL, "last" to SyncDirection.PUSH), api.writes)
    }

    @Test
    fun aChangedPlaybackFieldStopsBeforeTheNextWriteEvenWhenFavoritesStillDiffer() = runBlocking {
        val api = Fixture(profile)
        val batch = api.batch(row("one"), row("two"), row("three"))
        batch.scan()
        batch.differences.forEach { batch.choose(it, SyncDirection.PUSH) }
        batch.ask()
        api.modify = { if (it.binding.remoteId == "two") it.copy(positionTicks = 700) else it }
        batch.confirm()
        assertEquals(FavoriteStage.Failed, batch.stage)
        assertEquals(ServerError.STALE, batch.failure)
        assertEquals(1, batch.applied)
        assertEquals("two", batch.current?.remoteId)
        batch.scan()
        batch.confirm()
        assertEquals(listOf("one" to SyncDirection.PUSH), api.writes)
        assertEquals(listOf("one", "two", "three", "one", "two"), api.reads)
    }

    @Test
    fun mixedAccountsUnreadableRowsAndDisconnectionsCannotAuthorizeChanges() = runBlocking {
        val api = Fixture(profile)
        val mixed = api.batch(row("first"), row("other").copy(profileId = "away"))
        mixed.scan()
        assertEquals(ServerError.STALE, mixed.failure)
        assertTrue(api.reads.isEmpty())
        val broken = api.batch(row("one"), row("two"), row("three"))
        api.modify = { if (it.binding.remoteId == "two") throw ServerFailure(ServerError.UNSUPPORTED) else it }
        broken.scan()
        assertTrue(broken.differences.isEmpty())
        assertEquals(ServerError.UNSUPPORTED, broken.failure)
        assertEquals(listOf("one", "two"), api.reads)
        api.modify = { it }
        val active = api.batch(row("one"))
        active.scan()
        active.choose(active.differences.single(), SyncDirection.PULL)
        active.ask()
        active.disconnected()
        active.confirm()
        assertEquals(FavoriteStage.Failed, active.stage)
        assertTrue(api.writes.isEmpty())
    }

    @Test
    fun uncertainWritesAndManualStopsLeaveLaterItemsAlone() = runBlocking {
        for (interrupted in listOf(true, false)) {
            val api = Fixture(profile)
            val batch = api.batch(row("one"), row("two"))
            batch.scan()
            batch.differences.forEach { batch.choose(it, SyncDirection.PUSH) }
            batch.ask()
            api.afterWrite = {
                if (interrupted) throw ServerFailure(ServerError.OFFLINE)
                batch.stop()
            }
            batch.confirm()
            batch.confirm()
            assertEquals(if (interrupted) FavoriteStage.Failed else FavoriteStage.Stopped, batch.stage)
            assertEquals(if (interrupted) 0 else 1, batch.applied)
            assertEquals(interrupted, batch.uncertain)
            assertEquals(listOf("one" to SyncDirection.PUSH), api.writes)
        }
    }

    @Test
    fun embyPushRequiresASelectionAndExplicitConfirmation() = runComposeUiTest {
        val api = Fixture(profile)
        val batch = api.batch(row("film"))
        setContent { MomentlyTheme { FavoriteBatchScreen(batch, true) {} } }
        fun await(tag: String) {
            waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
            }
        }
        await("batchReview")
        onNodeWithTag("batchReview").assertIsNotEnabled()
        onNodeWithTag("batchList").performScrollToNode(hasTestTag("batch-SKIP-film"))
        onNodeWithTag("batch-SKIP-film").assertIsSelected()
        onNodeWithTag("batch-PUSH-film").performScrollTo().performClick()
        onNodeWithTag("batchReview").performClick()
        onNodeWithTag("batchEmbyWarning").assertExists()
        onNodeWithTag("batchCancel").performClick()
        runOnIdle { assertTrue(api.writes.isEmpty()) }
        onNodeWithTag("batchReview").performClick()
        onNodeWithTag("batchConfirm").performClick()
        await("batchDone")
        runOnIdle { assertEquals(listOf("film" to SyncDirection.PUSH), api.writes) }
    }

    @Test
    fun explicitEntryChecksOnlyTheFilteredAccountRowsAndBackReloadsLinks() {
        val directory = Files.createTempDirectory("momently-favorite-batch")
        val library = openMediaLibrary(directory.resolve("library.db"))
        val base = openServers(library.servers)
        val reads = CopyOnWriteArrayList<String>()
        val manager = object : ServerManager by base {
            override val connected = flowOf(setOf(profile.id))
            override suspend fun bindings(profile: ServerProfile) = listOf(row("film"), row("other"))
            override suspend fun compare(profile: ServerProfile, expected: ServerBinding): FavoriteReview {
                reads.add(expected.remoteId)
                return FavoriteReview(expected, expected.localFavorite, false, 0)
            }
            override suspend fun syncFavorite(
                profile: ServerProfile, review: FavoriteReview, direction: SyncDirection,
            ) = error("A read-only check must not write")
        }
        try {
            runComposeUiTest {
                setContent { MomentlyTheme { ServerSyncScreen(manager, profile) {} } }
                fun waitFor(tag: String) {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
                    }
                }
                waitFor("batchFavorites")
                onNodeWithTag("syncQuery").performTextInput("film")
                assertTrue(reads.isEmpty())
                onNodeWithTag("batchFavorites").performScrollTo().performClick()
                waitUntil(timeoutMillis = 10_000) { reads.isNotEmpty() }
                onNodeWithTag("batchReview").assertDoesNotExist()
                onNodeWithTag("batchBack").performClick()
                waitFor("batchFavorites")
                onNodeWithTag("syncQuery").assertTextContains("film")
                assertEquals(listOf("film"), reads.toList())
            }
        } finally {
            base.close()
            library.close()
            directory.toFile().deleteRecursively()
        }
    }
}
