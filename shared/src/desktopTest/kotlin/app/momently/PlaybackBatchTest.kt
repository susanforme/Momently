package app.momently

import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.data.servers.openServers
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class PlaybackBatchTest {
    private val jelly = ServerProfile("profile", ServerKind.JELLYFIN, "Home", "https://example.org", "server", "user", "name")
    private val emby = jelly.copy(kind = ServerKind.EMBY)
    private val movie = ServerBinding(
        jelly.id, "library", "film", MediaRef(MediaKind.MOVIE, "movie"), "Film", "Film",
        false, false, true, 500L, localRating = 9, localPositionTicks = 1_000L,
    )
    private val series = movie.copy(remoteId = "show", ref = MediaRef(MediaKind.SERIES, "show"))

    @Test
    fun onlyComparableRatingsIncludeSeriesAndEmbyCannotPushOrRate() = runBlocking {
        val rows = listOf(movie, series,
            movie.copy(remoteId = "unknownLocal", localPositionTicks = null, localRating = null),
            movie.copy(remoteId = "unknownRemote"), movie.copy(remoteId = "equal"))
        for (field in listOf(ReviewField.Position, ReviewField.Rating)) {
            for (owner in listOf(emby, jelly)) {
                val writes = mutableListOf<SyncDirection>()
                val reads = mutableListOf<String>()
                val plan = FavoriteBatch(owner, rows, { profile, row ->
                    assertEquals(owner, profile)
                    reads += row.remoteId
                    when (row.remoteId) {
                        "unknownRemote" -> FavoriteReview(row, true, false, null, null)
                        "show", "equal" -> FavoriteReview(row, true, false, row.localPositionTicks, row.localRating)
                        else -> FavoriteReview(row, true, false, 0L, 0)
                    }
                }, { _, _, direction -> writes += direction }, field)
                plan.scan()
                if (owner == emby && field == ReviewField.Rating) {
                    assertEquals(ServerError.UNSUPPORTED, plan.failure)
                    assertTrue(reads.isEmpty())
                    continue
                }
                assertEquals(if (field == ReviewField.Rating) 5 else 4, plan.total)
                assertEquals(2, plan.ignored)
                assertEquals(field == ReviewField.Rating, "show" in reads)
                val review = plan.differences.single()
                assertEquals(movie, review.binding)
                assertEquals(0, plan.count)
                plan.choose(review, SyncDirection.PUSH)
                if (owner == emby) assertEquals(0, plan.count) else assertEquals(1, plan.pushes)
                plan.choose(review, SyncDirection.PULL)
                assertEquals(if (field == ReviewField.Position) PositionRisk.Clear else null, plan.risk(review))
                plan.ask()
                assertTrue(writes.isEmpty())
                plan.confirm()
                assertEquals(listOf(SyncDirection.PULL), writes)
            }
        }
    }

    @Test
    fun jellyfinWritesOnlyTheRequestedFieldAndRechecksAChangedRating() {
        val directory = Files.createTempDirectory("momently-playback-batch")
        val library = openMediaLibrary(directory.resolve("library.db"))
        val delegate = openServers(library.servers)
        var last: FavoriteReview? = null
        var unsupported = false
        val writes = mutableListOf<Pair<PlaybackField, SyncDirection>>()
        val manager = object : ServerManager by delegate {
            override suspend fun compare(profile: ServerProfile, expected: ServerBinding) =
                FavoriteReview(expected, true, false, 15_000L, if (unsupported) null else 12, unsupported).also { last = it }

            override suspend fun syncField(
                profile: ServerProfile, review: FavoriteReview, field: PlaybackField, direction: SyncDirection,
            ) {
                assertSame(last, review)
                assertEquals(jelly, profile)
                assertEquals(if (field == PlaybackField.POSITION) movie else series, review.binding)
                writes += field to direction
            }
        }
        try {
            runBlocking {
                for (field in listOf(ReviewField.Position, ReviewField.Rating)) {
                    val batch = manager.reviewBatch(jelly, listOf(movie, series), field)
                    batch.scan()
                    val selected = if (field == ReviewField.Position) movie else series
                    val row = batch.differences.single { it.binding == selected }
                    batch.choose(row, SyncDirection.PUSH)
                    if (field == ReviewField.Position) assertEquals(PositionRisk.Rewind, batch.risk(row))
                    batch.ask()
                    batch.confirm()
                    assertEquals(FavoriteStage.Complete, batch.stage)
                }
                val stale = manager.reviewBatch(jelly, listOf(movie), ReviewField.Rating)
                stale.scan()
                stale.choose(stale.differences.single(), SyncDirection.PUSH)
                stale.ask()
                unsupported = true
                stale.confirm()
                assertEquals(ServerError.STALE, stale.failure)
                val ignored = manager.reviewBatch(jelly, listOf(movie), ReviewField.Rating)
                ignored.scan()
                assertEquals(1, ignored.ignored)
                assertTrue(ignored.differences.isEmpty())
                assertEquals(listOf(PlaybackField.POSITION to SyncDirection.PUSH,
                    PlaybackField.RATING to SyncDirection.PUSH), writes)
            }
        } finally {
            delegate.close()
            library.close()
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun jellyfinSeriesOnlyMenuOffersRatingsButNeverMoviePositions() = runComposeUiTest {
        val opened = mutableListOf<ReviewField>()
        setContent { MomentlyTheme { BatchActions(jelly, listOf(series), true) { opened += it } } }
        onNodeWithTag("batchMovieMenu").performClick()
        onNodeWithTag("batchPositions").assertDoesNotExist()
        onNodeWithTag("batchRatings").performClick()
        runOnIdle { assertEquals(listOf(ReviewField.Rating), opened) }
    }

    @Test
    fun jellyfinRatingWarningsAppearBeforeSendingAndUnsupportedScoresAreProtected() {
        val directory = Files.createTempDirectory("momently-playback-review")
        val library = openMediaLibrary(directory.resolve("library.db"))
        val delegate = openServers(library.servers)
        var unsupported = true
        var writes = 0
        val manager = object : ServerManager by delegate {
            override val connected = flowOf(setOf(jelly.id))
            override suspend fun bindings(profile: ServerProfile) = listOf(movie)
            override suspend fun compare(profile: ServerProfile, expected: ServerBinding) =
                FavoriteReview(expected, true, true, 0L, if (unsupported) null else 12, unsupported)
            override suspend fun syncField(
                profile: ServerProfile, review: FavoriteReview, field: PlaybackField, direction: SyncDirection,
            ) {
                assertEquals(PlaybackField.RATING, field)
                assertEquals(SyncDirection.PUSH, direction)
                writes++
            }
        }
        try {
            runComposeUiTest {
                setContent { MomentlyTheme { ServerSyncScreen(manager, jelly) {} } }
                fun await(tag: String) {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
                    }
                }
                await("syncCompare-film")
                onNodeWithTag("syncCompare-film").performScrollTo().performClick()
                await("syncRatingUnsupported")
                onNodeWithTag("syncRatingPush").assertDoesNotExist()
                onNodeWithTag("syncRatingPull").assertDoesNotExist()
                onNodeWithTag("syncBack").performClick()
                runOnIdle { unsupported = false }
                await("batchMovieMenu")
                onNodeWithTag("batchMovieMenu").performScrollTo().performClick()
                onNodeWithTag("batchRatings").performClick()
                await("batchReview")
                onNodeWithTag("batchReview").assertIsNotEnabled()
                onNodeWithTag("batchList").performScrollToNode(hasTestTag("batch-PUSH-film"))
                onNodeWithTag("batch-PUSH-film").performScrollTo().performClick()
                onNodeWithTag("batchRisk-film").assertExists()
                onNodeWithTag("batchReview").performClick()
                onNodeWithTag("batchRatingWarning").assertExists()
                runOnIdle { assertEquals(0, writes) }
                onNodeWithTag("batchConfirm").performClick()
                await("batchDone")
                runOnIdle { assertEquals(1, writes) }
            }
        } finally {
            delegate.close()
            library.close()
            directory.toFile().deleteRecursively()
        }
    }
}
