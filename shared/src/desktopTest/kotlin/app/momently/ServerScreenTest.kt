package app.momently

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.momently.media.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow

@OptIn(ExperimentalTestApi::class)
class ServerScreenTest {
    private class TestServer : ServerManager {
        override val profiles = MutableStateFlow(emptyList<ServerProfile>())
        override val connected = MutableStateFlow(emptySet<String>())
        val match = ImportMatch(
            RemoteItem("film", MediaKind.MOVIE, "Lost city"), MatchKind.SUGGESTED,
            listOf(LocalMatch("target", "Lost city")),
        )
        var imports = emptyList<ImportChoice>()
        var withConflict = false
        val translated = LocalMatch("local-01234567", "Ciudad perdida", 2022)

        override suspend fun findLocal(kind: MediaKind, query: String): List<LocalMatch> {
            assertEquals(MediaKind.MOVIE, kind)
            val other = LocalMatch("local-87654321", translated.title, 1990)
            return listOf(other, translated).filter { it.title.contains(query, ignoreCase = true) }
        }

        override suspend fun login(
            kind: ServerKind, name: String, baseUrl: String, username: String, password: String,
        ): ServerProfile {
            assertEquals(ServerKind.JELLYFIN, kind)
            val profile = ServerProfile("p", kind, name, baseUrl, "server", "user", username)
            reconnect(profile, password)
            profiles.value = listOf(profile)
            return profile
        }

        override suspend fun reconnect(profile: ServerProfile, password: String) {
            if (password != "fixture") throw ServerFailure(ServerError.AUTH)
            connected.value = setOf(profile.id)
        }

        override suspend fun signOut(profile: ServerProfile) {
            connected.value = emptySet()
        }

        override suspend fun remove(profile: ServerProfile) {
            signOut(profile)
            profiles.value = emptyList()
        }

        var savedOffset: Int? = null
        var staleBoundary = false
        var stalePreflight = false
        var emptySubmissions = 0
        val offsets = mutableListOf<Int>()
        override suspend fun views(profile: ServerProfile) = listOf(ServerView("library", "Library", savedOffset))

        override suspend fun preview(profile: ServerProfile, view: ServerView, offset: Int): ImportPage {
            offsets += offset
            if (withConflict) {
                val conflict = match.copy(item = match.item.copy(id = "conflict"), match = MatchKind.CONFLICT)
                return ImportPage(listOf(match, conflict), null, total = 2)
            }
            if (offset == 0) return ImportPage(listOf(match), 1, total = 2)
            if (staleBoundary) throw ServerFailure(ServerError.STALE)
            assertEquals(1, offset)
            val show = RemoteItem("show", MediaKind.SERIES, "The lakes")
            return ImportPage(listOf(ImportMatch(show, MatchKind.NEW, emptyList())), null, total = 2)
        }

        override suspend fun importItems(
            profile: ServerProfile, view: ServerView, choices: List<ImportChoice>,
        ): ImportResult {
            if (stalePreflight) throw ServerFailure(ServerError.STALE)
            if (choices.isEmpty()) emptySubmissions++
            savedOffset = if (offsets.last() == 0) 1 else null
            imports = choices
            val new = choices.count { it.localId == null }
            return ImportResult(new, choices.size - new, 0)
        }

        var saved: ServerBinding? = ServerBinding(
            "p", "library", "film", MediaRef(MediaKind.MOVIE, "target"), "Lost city", "La ciudad",
            localFavorite = false, remoteFavorite = true, played = false, positionTicks = null,
        )
        var remote = true
        var played: Boolean? = null
        var ticks: Long? = null
        val playedChanges = mutableListOf<SyncDirection>()
        var failNext = false
        var reads = 0
        val directions = mutableListOf<SyncDirection>()

        val episodeSelections = mutableListOf<Set<String>>()
        private val localEpisodes = mutableListOf(LocalEpisode(1, 1, false, 7))
        override suspend fun episodes(profile: ServerProfile, expected: ServerBinding, offset: Int): EpisodeReview {
            assertEquals(saved, expected)
            val page = when (offset) {
                0 -> EpisodePage(listOf(
                    RemoteEpisode("first", 1, 1, "First", true, null),
                    RemoteEpisode("regular", 1, 2, "Second", true, 8_999_999_999L),
                    RemoteEpisode("extra", 0, 1, "Bonus", false, null),
                ), nextOffset = 4, total = 5, skipped = 1)
                4 -> EpisodePage(listOf(RemoteEpisode("third", 1, 3, "Third", false, null)), null, total = 5)
                else -> error("Unexpected offset")
            }
            return EpisodeReview(expected, offset, page, localEpisodes.toList())
        }

        override suspend fun importEpisodes(profile: ServerProfile, review: EpisodeReview, selectedIds: Set<String>): Int {
            episodeSelections += selectedIds
            review.page.items.filter { it.id in selectedIds }.forEach {
                localEpisodes += LocalEpisode(it.season, it.number, it.played == true, ((it.positionTicks ?: 0) / 600_000_000L).toInt())
            }
            return selectedIds.size
        }

        override suspend fun bindings(profile: ServerProfile) = listOfNotNull(saved)
        override suspend fun unlink(profile: ServerProfile, expected: ServerBinding) {
            assertEquals(saved, expected)
            saved = null
        }

        override suspend fun compare(profile: ServerProfile, expected: ServerBinding): FavoriteReview {
            assertEquals(saved, expected)
            reads++
            return FavoriteReview(expected, remote, played, ticks)
        }

        override suspend fun syncPlayed(profile: ServerProfile, review: FavoriteReview, direction: SyncDirection) {
            assertEquals(saved, review.binding)
            playedChanges += direction
            if (direction == SyncDirection.PUSH) played = true
            saved = review.binding.copy(localPlayed = true, played = true)
        }

        override suspend fun syncFavorite(profile: ServerProfile, review: FavoriteReview, direction: SyncDirection) {
            assertEquals(saved, review.binding)
            directions += direction
            if (failNext) {
                failNext = false
                throw ServerFailure(ServerError.OFFLINE)
            }
            if (direction == SyncDirection.PUSH) remote = review.binding.localFavorite
            saved = review.binding.copy(localFavorite = remote, remoteFavorite = remote)
        }
    }

    @Test
    fun signInReviewImportAndReconnect() = runComposeUiTest {
        val manager = TestServer()
        setContent {
            MomentlyTheme {
                Box(Modifier.width(390.dp).height(700.dp)) { ServerScreen(manager) {} }
            }
        }

        fun awaitTag(tag: String) {
            waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
            }
        }

        fun click(tag: String) {
            awaitTag(tag)
            onNodeWithTag(tag).performScrollTo().assertIsEnabled().performClick()
        }

        click("serverAdd")
        click("serverKind-JELLYFIN")
        onNodeWithTag("serverName").performTextInput("Living room")
        onNodeWithTag("serverAddress").performTextInput("https://example.org")
        onNodeWithTag("serverUsername").performTextInput("reader")
        onNodeWithTag("serverPassword").performTextInput("invalid")
        click("serverSubmit")
        awaitTag("serverNotice")
        // Appending another attempt succeeds only if the original password has been cleared.
        onNodeWithTag("serverUsername").assertTextContains("reader")
        onNodeWithTag("serverPassword").performTextInput("fixture")
        click("serverSubmit")
        click("serverView-library")
        awaitTag("serverRow-film")
        onNodeWithTag("serverSkip-film").assertIsSelected()
        assertTrue(manager.imports.isEmpty())
        click("serverMatch-film-target")
        onNodeWithTag("serverList").performScrollToNode(hasTestTag("serverApply"))
        click("serverApply")
        awaitTag("serverReceipt")
        assertEquals(listOf(ImportChoice(manager.match.item, "target", manager.match)), manager.imports)
        click("serverNext")
        awaitTag("serverRow-show")
        onNodeWithTag("serverCreate-show").assertIsSelected()
        onNodeWithTag("serverList").performScrollToNode(hasTestTag("serverApply"))
        click("serverApply")
        click("serverDone")
        click("serverSignOut-p")
        click("serverLogin-p")
        onNodeWithTag("serverAddress").assertDoesNotExist()
        onNodeWithTag("serverPassword").performTextInput("fixture")
        click("serverSubmit")
        awaitTag("serverView-library")
        onNodeWithTag("serverBack").performClick()
        click("serverRemove-p")
        assertEquals(1, manager.profiles.value.size)
        onNodeWithTag("serverConfirm").performClick()
        awaitTag("serverNotice")
        assertTrue(manager.profiles.value.isEmpty())
    }

    @Test
    fun favoriteWritesRequireConfirmationAndANewComparisonAfterFailure() = runComposeUiTest {
        val manager = TestServer()
        val profile = ServerProfile("p", ServerKind.JELLYFIN, "Living room", "https://example.org", "server", "user", "reader")
        manager.profiles.value = listOf(profile)
        setContent { MomentlyTheme { ServerScreen(manager) {} } }

        fun find(tag: String): SemanticsNodeInteraction {
            waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
            }
            return onNodeWithTag(tag)
        }

        fun click(tag: String) {
            waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
            }
            onNodeWithTag(tag).performScrollTo().performClick()
        }

        click("serverSync-p")
        find("syncCompare-film").assertIsNotEnabled()
        find("syncQuery").performTextReplacement("ciudad")
        find("syncCompare-film").assertExists()
        assertEquals(0, manager.reads)
        runOnIdle { manager.connected.value = setOf("p") }

        click("syncCompare-film")
        click("syncPull")
        assertTrue(manager.directions.isEmpty())
        find("syncConfirm").performClick()
        find("syncCompare-film")
        assertEquals(true, manager.saved?.localFavorite)

        runOnIdle {
            manager.remote = false
            manager.failNext = true
        }
        click("syncCompare-film")
        click("syncPush")
        find("syncConfirm").performClick()
        find("syncNotice").assertExists()
        onNodeWithTag("syncPush").assertDoesNotExist()
        assertEquals(false, manager.remote)
        click("syncCompare-film")
        click("syncPush")
        find("syncConfirm").performClick()
        find("syncCompare-film")
        assertEquals(true, manager.remote)
        assertEquals(3, manager.reads)
        assertEquals(listOf(SyncDirection.PULL, SyncDirection.PUSH, SyncDirection.PUSH), manager.directions)

        runOnIdle { manager.connected.value = emptySet() }
        click("syncUnlink-film")
        assertTrue(manager.saved != null)
        find("syncConfirm").performClick()
        find("syncEmpty").assertExists()
        assertEquals(null, manager.saved)
        assertTrue(manager.remote)
    }

    @Test
    fun watchedStatusDoesNotOfferResetsOrOverwriteResumePoints() {
        val binding = checkNotNull(TestServer().saved).copy(localPlayed = true)
        val review = FavoriteReview(binding, false, false, 0L)
        assertEquals(SyncDirection.PUSH, review.playedDirection(ServerKind.JELLYFIN))
        assertEquals(null, review.playedDirection(ServerKind.EMBY))
        assertEquals(null, review.copy(positionTicks = 1L).playedDirection(ServerKind.JELLYFIN))
        assertEquals(null, review.copy(positionTicks = null).playedDirection(ServerKind.JELLYFIN))
        assertEquals(null, review.copy(played = null).playedDirection(ServerKind.JELLYFIN))
        assertEquals(null, review.copy(played = true).playedDirection(ServerKind.JELLYFIN))
        val pull = review.copy(binding = binding.copy(localPlayed = false), played = true)
        for (kind in ServerKind.entries) {
            assertEquals(SyncDirection.PULL, pull.playedDirection(kind))
            assertEquals(null, pull.copy(binding = binding.copy(localPlayed = null)).playedDirection(kind))
            val series = pull.binding.copy(ref = MediaRef(MediaKind.SERIES, "show"))
            assertEquals(null, pull.copy(binding = series).playedDirection(kind))
        }
    }

    @Test
    fun watchedChangesRequireSeparateReviewsAndLeaveFavoritesAlone() = runComposeUiTest {
        val manager = TestServer()
        val profile = ServerProfile("p", ServerKind.JELLYFIN, "Living room", "https://example.org", "server", "user", "reader")
        manager.connected.value = setOf(profile.id)
        manager.saved = manager.saved?.copy(localPlayed = false)
        manager.played = true
        setContent { MomentlyTheme { ServerSyncScreen(manager, profile) {} } }
        fun click(tag: String) {
            waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
            }
            onNodeWithTag(tag).performScrollTo().performClick()
        }

        click("syncCompare-film")
        click("syncPlayedPull")
        assertTrue(manager.playedChanges.isEmpty())
        onNodeWithTag("syncConfirm").performClick()
        onNodeWithTag("syncPush").assertDoesNotExist()
        assertEquals(true, manager.saved?.localPlayed)
        runOnIdle {
            manager.played = false
            manager.ticks = 100L
        }
        click("syncCompare-film")
        onNodeWithTag("syncPlayedReadOnly").assertExists()
        onNodeWithTag("syncPlayedPush").assertDoesNotExist()
        onNodeWithTag("syncBack").performClick()
        runOnIdle { manager.ticks = 0L }
        click("syncCompare-film")
        click("syncPlayedPush")
        assertEquals(false, manager.played)
        onNodeWithTag("syncConfirm").performClick()
        runOnIdle {
            assertEquals(true, manager.played)
            assertEquals(3, manager.reads)
            assertEquals(listOf(SyncDirection.PULL, SyncDirection.PUSH), manager.playedChanges)
            assertTrue(manager.directions.isEmpty())
            assertEquals(false, manager.saved?.localFavorite)
        }
    }

    @Test
    fun importResumeFollowsAppliedPagesAndCanRecoverFromChangedLibrary() = runComposeUiTest {
        val manager = TestServer()
        val profile = ServerProfile("p", ServerKind.EMBY, "Home", "https://example.org", "server", "user", "reader")
        manager.profiles.value = listOf(profile)
        manager.connected.value = setOf(profile.id)
        setContent { MomentlyTheme { ServerScreen(manager) {} } }

        fun click(tag: String) {
            waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
            }
            onNodeWithTag(tag).performScrollTo().performClick()
        }

        fun back() = onNodeWithTag("serverBack").performClick()
        fun footer(tag: String) {
            onNodeWithTag("serverList").performScrollToNode(hasTestTag(tag))
            click(tag)
        }

        click("serverBrowse-p")
        click("serverView-library")
        onNodeWithTag("serverRange").assertTextContains("1–1", substring = true)
        footer("serverSkipPage")
        back()
        onNodeWithTag("serverResume-library").assertDoesNotExist()

        click("serverView-library")
        click("serverMatch-film-target")
        footer("serverApply")
        back()
        click("serverResume-library")
        onNodeWithTag("serverRange").assertTextContains("2–2", substring = true)
        back()
        back()
        // Reopen the saved view. A changed boundary should leave the start-over action available.
        click("serverBrowse-p")
        runOnIdle { manager.staleBoundary = true }
        click("serverResume-library")
        onNodeWithTag("serverNotice").assertExists()
        click("serverView-library")
        onNodeWithTag("serverRow-film").assertExists()
        back()
        runOnIdle { manager.staleBoundary = false }
        click("serverResume-library")
        footer("serverApply")
        back()
        onNodeWithTag("serverView-library").assertExists()
        onNodeWithTag("serverResume-library").assertDoesNotExist()
        assertEquals(listOf(0, 1, 0, 1, 1, 0, 1), manager.offsets)
        assertEquals(null, manager.savedOffset)
    }

    @Test
    fun episodeImportProtectsExistingEntriesAndRequiresOptInForSpecials() = runComposeUiTest {
        val manager = TestServer()
        val profile = ServerProfile("p", ServerKind.EMBY, "Home", "https://example.org", "server", "user", "reader")
        manager.connected.value = setOf(profile.id)
        manager.saved = manager.saved?.copy(remoteId = "show", ref = MediaRef(MediaKind.SERIES, "series"))
        setContent { MomentlyTheme { ServerSyncScreen(manager, profile) {} } }

        fun await(tag: String) {
            waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
            }
        }
        fun scroll(tag: String): SemanticsNodeInteraction {
            onNodeWithTag("episodesList").performScrollToNode(hasTestTag(tag))
            return onNodeWithTag(tag)
        }

        await("syncEpisodes-show")
        onNodeWithTag("syncEpisodes-show").performScrollTo().performClick()
        await("episodesApply")
        onNodeWithTag("episodesApply").assertIsNotEnabled()
        scroll("episode-first").assertIsNotEnabled().assertTextContains("7", substring = true)
        scroll("episodesSelect").performClick()
        scroll("episode-regular").assertIsOn().assertTextContains("14", substring = true)
        scroll("episode-extra").assertIsOff().performClick()
        onNodeWithTag("episodesBack").performClick()
        onNodeWithTag("episodesKeep").performClick()
        assertTrue(manager.episodeSelections.isEmpty())
        onNodeWithTag("episodesApply").assertIsEnabled().performClick()
        await("episodesResult")
        assertEquals(listOf(setOf("regular", "extra")), manager.episodeSelections)
        onNodeWithTag("episodesApply").assertDoesNotExist()
        scroll("episodesNext").performClick()
        await("episodesApply")
        scroll("episode-third").assertIsOff().performClick()
        scroll("episodesPrevious").performClick()
        onNodeWithTag("episodesDiscard").performClick()
        await("episode-first")
        scroll("episode-regular").assertIsNotEnabled()
        onNodeWithTag("episodesApply").assertDoesNotExist()
        assertEquals(1, manager.episodeSelections.size)
    }

    @Test
    fun manualTitleMatchIsReviewedBeforeImportAndConflictingLinksAreSkipped() = runComposeUiTest {
        val manager = TestServer()
        val profile = ServerProfile("p", ServerKind.EMBY, "Home", "https://example.org", "server", "user", "reader")
        manager.profiles.value = listOf(profile)
        manager.connected.value = setOf(profile.id)
        manager.withConflict = true
        setContent { MomentlyTheme { ServerScreen(manager) {} } }

        fun find(tag: String): SemanticsNodeInteraction {
            waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
            }
            return onNodeWithTag(tag)
        }

        find("serverBrowse-p").performScrollTo().performClick()
        find("serverView-library").performScrollTo().performClick()
        find("serverFind-film").performScrollTo().performClick()
        find("serverLocalQuery").performTextInput("Ciudad")
        val result = manager.translated
        find("serverResult-" + result.id)
            .assertTextContains("2022", substring = true)
            .assertTextContains("01234567", substring = true)
            .performClick()
        find("serverTarget-film").assertTextContains(result.title, substring = true)
        assertTrue(manager.imports.isEmpty())
        onNodeWithTag("serverList").performScrollToNode(hasTestTag("serverConflict-conflict"))
        onNodeWithTag("serverFind-conflict").assertDoesNotExist()
        onNodeWithTag("serverCreate-conflict").assertDoesNotExist()
        onNodeWithTag("serverList").performScrollToNode(hasTestTag("serverApply"))
        find("serverApply").performScrollTo().performClick()
        find("serverReceipt")
        assertEquals(listOf(ImportChoice(manager.match.item, result.id, manager.match, manual = result)), manager.imports)
    }

    @Test
    fun invalidatedReviewsRequireRefreshAndClearingTheCheckpointNeedsConfirmation() = runComposeUiTest {
        val manager = TestServer()
        val profile = ServerProfile("p", ServerKind.EMBY, "Home", "https://example.org", "server", "user", "reader")
        manager.profiles.value = listOf(profile)
        manager.connected.value = setOf(profile.id)
        manager.savedOffset = 1
        manager.staleBoundary = true
        setContent { MomentlyTheme { ServerScreen(manager) {} } }

        fun find(tag: String): SemanticsNodeInteraction {
            waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
            }
            return onNodeWithTag(tag)
        }
        fun scroll(tag: String): SemanticsNodeInteraction {
            onNodeWithTag("serverList").performScrollToNode(hasTestTag(tag))
            return onNodeWithTag(tag)
        }

        find("serverBrowse-p").performScrollTo().performClick()
        find("serverView-library").performScrollTo().performClick()
        scroll("serverSkipPage").performClick()
        find("serverRefreshRequired")
        scroll("serverFind-film").assertIsNotEnabled()
        scroll("serverSkipPage").assertIsNotEnabled()
        runOnIdle { manager.staleBoundary = false }
        scroll("serverRefresh").performClick()
        scroll("serverSkipPage").performClick()
        runOnIdle { manager.stalePreflight = true }
        scroll("serverApply").performClick()
        find("serverRefreshRequired")
        scroll("serverApply").assertIsNotEnabled()
        assertEquals(1, manager.savedOffset)

        runOnIdle { manager.stalePreflight = false }
        scroll("serverRefresh").performClick()
        scroll("serverSkipAll").performClick()
        scroll("serverFinishEmpty").performClick()
        find("serverCancel").performClick()
        assertEquals(0, manager.emptySubmissions)
        assertEquals(1, manager.savedOffset)
        scroll("serverFinishEmpty").performClick()
        find("serverConfirm").performClick()
        find("serverReceipt")
        assertEquals(1, manager.emptySubmissions)
        assertEquals(null, manager.savedOffset)
        onNodeWithTag("serverBack").performClick()
        find("serverView-library")
        onNodeWithTag("serverResume-library").assertDoesNotExist()
    }
}
