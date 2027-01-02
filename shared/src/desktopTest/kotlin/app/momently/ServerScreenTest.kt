package app.momently

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.momently.media.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow

@OptIn(ExperimentalTestApi::class)
class ServerScreenTest {
    private class TestServer : ServerManager {
        override val profiles = MutableStateFlow(emptyList<ServerProfile>())
        override val connected = MutableStateFlow(emptySet<String>())
        override val progress = MutableStateFlow(emptyMap<String, SyncProgress>())
        var settings = SyncStatus()
        var vaultAvailable = true
        var pauseForTest = false
        val checks = mutableListOf<SyncOptions>()

        override suspend fun status(profile: ServerProfile) = settings

        override suspend fun configure(profile: ServerProfile, options: SyncOptions) {
            if (options.remember && !vaultAvailable) throw ServerFailure(ServerError.VAULT)
            settings = settings.copy(options = options)
        }

        override suspend fun runSync(profile: ServerProfile): SyncReport {
            checks += settings.options
            progress.value = mapOf(profile.id to SyncProgress(1, 2, 0, 0))
            fun record(outcome: SyncOutcome): SyncReport {
                val result = SyncReport(1_800_000_000_000L + checks.size, outcome, 2, 0, 1)
                settings = settings.copy(history = settings.history + result, unresolved = 1)
                return result
            }
            try {
                if (pauseForTest) awaitCancellation()
                return record(SyncOutcome.SUCCESS)
            } catch (cancelled: CancellationException) {
                record(SyncOutcome.PAUSED)
                throw cancelled
            } finally {
                progress.value = emptyMap()
            }
        }

        val watchedPreviews = mutableListOf<WatchedPreview>()
        val selections = mutableListOf<Set<String>>()
        var failBatch = false
        override suspend fun previewWatched(profile: ServerProfile): WatchedPreview {
            val rows = listOf(
                WatchedSuggestion("film", "Lost city", SyncDirection.PULL),
                WatchedSuggestion("episode", "First episode", SyncDirection.PUSH),
            )
            return WatchedPreview(rows).also { watchedPreviews += it }
        }

        override suspend fun confirmWatched(
            profile: ServerProfile, preview: WatchedPreview, selectedIds: Set<String>,
        ): WatchedResult {
            assertTrue(preview === watchedPreviews.last())
            selections += selectedIds
            if (failBatch) throw ServerFailure(ServerError.OFFLINE)
            return WatchedResult(selectedIds.size, 0)
        }

        var match = ImportMatch(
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
        override suspend fun views(profile: ServerProfile) = listOf(ServerView("library", "Library", savedOffset, music = match.item.kind == MediaKind.MUSIC))

        val discoveries = mutableListOf<Int>()
        override suspend fun discover(profile: ServerProfile, view: ServerView, offset: Int): ImportPage {
            discoveries += offset
            val linked = match.copy(match = MatchKind.LINKED)
            if (offset == 0) return ImportPage(listOf(linked), 1, total = 2)
            val show = RemoteItem("show", MediaKind.SERIES, "The lakes")
            return ImportPage(listOf(ImportMatch(show, MatchKind.NEW, emptyList())), null, total = 2)
        }

        override suspend fun previewDiscovery(profile: ServerProfile, view: ServerView, offset: Int) =
            preview(profile, view, offset)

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
        var posterReads = 0
        val posterValid = MutableStateFlow(true)
        override fun posterActive(profile: ServerProfile, artwork: Artwork) = posterValid
        override fun discardPoster(profile: ServerProfile, artwork: Artwork) { posterValid.value = false }
        override suspend fun confirmPoster(
            profile: ServerProfile, expected: ServerBinding, artwork: Artwork, store: EnrichmentStore,
        ) {
            check(posterValid.value)
            store.setArtwork(expected.ref, artwork)
        }
        override suspend fun previewPoster(profile: ServerProfile, expected: ServerBinding): Artwork {
            assertEquals(saved, expected)
            posterReads++
            posterValid.value = true
            val out = java.io.ByteArrayOutputStream()
            javax.imageio.ImageIO.write(java.awt.image.BufferedImage(8, 12, 1), "png", out)
            return inspectArtwork(out.toByteArray(), ArtworkSource.SERVER).copy(linkedId = profile.id + ":" + expected.remoteId)
        }
        var remote = true
        var played: Boolean? = null
        var ticks: Long? = null
        var rating: Int? = null
        val fieldChanges = mutableListOf<Pair<PlaybackField, SyncDirection>>()
        val playedChanges = mutableListOf<SyncDirection>()
        var failNext = false
        var reads = 0
        val directions = mutableListOf<SyncDirection>()

        val episodeSelections = mutableListOf<Set<String>>()
        val localEpisodes = mutableListOf(LocalEpisode(1, 1, false, 7))
        var firstEpisode = RemoteEpisode("first", 1, 1, "First", true, null)
        var episodeConflicts = emptySet<String>()
        var firstLinked = true
        val linkChanges = mutableListOf<Boolean>()
        var episodeReads = 0
        val episodeChanges = mutableListOf<Pair<PlaybackField, SyncDirection>>()
        override suspend fun episodes(profile: ServerProfile, expected: ServerBinding, offset: Int): EpisodeReview {
            assertTrue(expected == saved || expected == other)
            episodeReads++
            val page = when (offset) {
                0 -> EpisodePage(listOf(
                    firstEpisode,
                    RemoteEpisode("regular", 1, 2, "Second", true, 8_999_999_999L),
                    RemoteEpisode("extra", 0, 1, "Bonus", false, null),
                ), nextOffset = 4, total = 5, skipped = 1)
                4 -> EpisodePage(listOf(RemoteEpisode("third", 1, 3, "Third", false, null)), null, total = 5)
                else -> error("Unexpected offset")
            }
            val identities = localEpisodes.map { local ->
                val row = page.items.singleOrNull { it.season == local.season && it.number == local.number }
                val linked = row?.takeUnless { it.id == "first" && !firstLinked }
                val remoteId = if (linked != null && linked.id in episodeConflicts) "old" else linked?.id
                EpisodeIdentity("local-${local.season}-${local.number}", local, "My episode", true, remoteId, linked?.title)
            }
            return EpisodeReview(expected, offset, page, identities)
        }

        override suspend fun setEpisodeLink(
            profile: ServerProfile, review: EpisodeReview, remoteId: String, link: Boolean,
        ) {
            assertEquals("first", remoteId)
            assertEquals(!firstLinked, link)
            linkChanges += link
            firstLinked = link
        }

        override suspend fun syncEpisode(
            profile: ServerProfile, review: EpisodeReview, remoteId: String, field: PlaybackField, direction: SyncDirection,
        ) {
            assertEquals(firstEpisode, review.page.items.single { it.id == remoteId })
            assertEquals(localEpisodes, review.existing)
            episodeChanges += field to direction
            val local = localEpisodes.first()
            val pull = direction == SyncDirection.PULL
            when (field) {
                PlaybackField.PLAYED -> if (pull) localEpisodes[0] = local.copy(watched = true)
                    else firstEpisode = firstEpisode.copy(played = true)
                PlaybackField.POSITION -> if (pull) localEpisodes[0] = local.copy(
                    progressMinutes = (requireNotNull(firstEpisode.positionTicks) / 600_000_000L).toInt(),
                ) else firstEpisode = firstEpisode.copy(positionTicks = local.progressMinutes * 600_000_000L)
                PlaybackField.RATING -> error("Episodes have no ratings")
            }
        }

        override suspend fun importEpisodes(profile: ServerProfile, review: EpisodeReview, selectedIds: Set<String>): Int {
            episodeSelections += selectedIds
            review.page.items.filter { it.id in selectedIds }.forEach {
                localEpisodes += LocalEpisode(it.season, it.number, it.played == true, ((it.positionTicks ?: 0) / 600_000_000L).toInt())
            }
            return selectedIds.size
        }

        var embyPositionWrite = false
        var other: ServerBinding? = null
        override suspend fun bindings(profile: ServerProfile) = listOfNotNull(other, saved)
        override suspend fun unlink(profile: ServerProfile, expected: ServerBinding) {
            assertEquals(saved, expected)
            saved = null
        }

        override suspend fun compare(profile: ServerProfile, expected: ServerBinding): FavoriteReview {
            assertEquals(saved, expected)
            reads++
            return FavoriteReview(expected, remote, played, ticks, rating, embyPositionWrite = embyPositionWrite)
        }

        override suspend fun syncField(
            profile: ServerProfile, review: FavoriteReview, field: PlaybackField, direction: SyncDirection,
        ) {
            assertEquals(saved, review.binding)
            fieldChanges += field to direction
            when (field) {
                PlaybackField.PLAYED -> syncPlayed(profile, review, direction)
                PlaybackField.RATING -> if (direction == SyncDirection.PUSH) rating = review.binding.localRating
                    else saved = review.binding.copy(localRating = review.remoteRating)
                PlaybackField.POSITION -> if (direction == SyncDirection.PUSH) ticks = review.binding.localPositionTicks
                    else saved = review.binding.copy(localPositionTicks = review.positionTicks)
            }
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
            saved = review.binding.copy(localFavorite = remote, remoteFavorite = remote, conflict = false)
        }
    }

    @Test
    fun desktopSourceFormFillsNarrowWindowsAndCapsTheBodyOnWideScreens() = runComposeUiTest {
        val manager = TestServer()
        val width = mutableStateOf(840.dp)
        setContent {
            MomentlyTheme { Box(Modifier.requiredWidth(width.value)) { ServerScreen(manager) {} } }
        }
        onNodeWithTag("serverAddTop").performClick()
        onNodeWithTag("serverSubmit").assertExists()
        onNodeWithTag("serverList").assertWidthIsEqualTo(840.dp)
        runOnIdle { width.value = 1320.dp }
        onNodeWithTag("serverList").assertWidthIsEqualTo(1152.dp)
        runOnIdle { width.value = 540.dp }
        onNodeWithTag("serverList").assertWidthIsEqualTo(540.dp)
    }

    @Test
    fun compactAddSheetHasTwoSupportedServicesAndDiscardsOnClose() = runComposeUiTest {
        val manager = TestServer()
        setContent {
            CompositionLocalProvider(LocalShellCompact provides true) {
                MomentlyTheme { Box(Modifier.width(390.dp).height(700.dp)) { ServerScreen(manager) {} } }
            }
        }
        fun click(tag: String) {
            waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
            }
            onNodeWithTag(tag).performScrollTo().performClick()
        }
        onNodeWithTag("serverBack").assertIsFocused()
        onNodeWithTag("serverAddTop").assertIsDisplayed().assertIsEnabled().performClick()
        click("serverKind-JELLYFIN")
        onNodeWithTag("serverKind-JELLYFIN").assertIsSelected()
        onNodeWithTag("serverKind-PLEX").assertDoesNotExist()
        onNodeWithTag("serverSubmit").assertIsNotEnabled()
        onNodeWithTag("serverPassword").performScrollTo().performTextInput("temporary")
        click("serverSheetClose")
        onNodeWithTag("serverAccessSheet").assertDoesNotExist()
        click("serverAdd")
        onNodeWithTag("serverKind-EMBY").assertIsSelected()
        click("serverSheetClose")
        assertTrue(manager.profiles.value.isEmpty())
    }

    @Test
    fun syncTabsReadScopeAndHistoryWithoutApplyingChanges() = runComposeUiTest {
        val manager = TestServer()
        val profile = ServerProfile("p", ServerKind.EMBY, "Home", "https://example.org", "server", "user", "reader")
        manager.connected.value = setOf("p")
        manager.settings = SyncStatus(history = listOf(SyncReport(1_800_000_000_000L, SyncOutcome.SUCCESS, 3, 0, 1)))
        setContent { MomentlyTheme { ServerSyncScreen(manager, profile) {} } }
        fun find(tag: String): SemanticsNodeInteraction {
            waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
            }
            return onNodeWithTag(tag)
        }
        find("syncTab-Logs").performClick()
        find("syncLog-0").performScrollTo().assertIsDisplayed()
        find("syncTab-Scope").performClick()
        find("syncTab-Scope").assertIsSelected()
        find("syncTab-Changes").performClick()
        find("syncCompare-film")
        assertEquals(0, manager.reads)
        assertTrue(manager.directions.isEmpty())
        assertTrue(manager.checks.isEmpty())
    }

    @Test
    fun sourceLinkUsesCurrentScopedBindingAndRejectsRemapping() = runComposeUiTest {
        val manager = TestServer()
        val profile = ServerProfile("p", ServerKind.EMBY, "Home", "https://example.org", "server", "user", "reader")
        val target = requireNotNull(manager.saved)
        manager.other = target.copy(remoteId = "other")
        manager.saved = target.copy(localFavorite = true)
        setContent { MomentlyTheme { ServerSyncScreen(manager, profile, target = target) {} } }
        fun visible(tag: String) {
            waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
            }
        }
        visible("syncCompare-film")
        onNodeWithTag("syncCompare-other").assertDoesNotExist()
        runOnIdle { manager.saved = target.copy(viewId = "unrelated") }
        onNodeWithTag("syncRefresh").performClick()
        visible("syncEmpty")
        onNodeWithTag("syncCompare-film").assertDoesNotExist()
        assertEquals(0, manager.reads)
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
        onNodeWithTag("serverAddress").performTextInput("http://192.168.1.2:8096/")
        onNodeWithTag("serverHttpWarning").assertExists()
        onNodeWithTag("serverAddress").performTextReplacement("https://example.org")
        onNodeWithTag("serverHttpWarning").assertDoesNotExist()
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
        assertEquals(setOf("p"), manager.connected.value)
        onNodeWithTag("serverConfirm").performClick()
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
        assertEquals(SyncDirection.PUSH, review.playedDirection(ServerKind.EMBY))
        assertEquals(null, review.copy(positionTicks = 1L).playedDirection(ServerKind.EMBY))
        assertEquals(null, review.copy(positionTicks = null).playedDirection(ServerKind.EMBY))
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
        onNodeWithTag("syncPlayedPull").assertDoesNotExist()
        click("syncPlayedAdvanced")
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
        onNodeWithTag("syncPlayedReadOnly").assertDoesNotExist()
        click("syncPlayedAdvanced")
        onNodeWithTag("syncPlayedReadOnly").assertExists()
        onNodeWithTag("syncPlayedPush").assertDoesNotExist()
        onNodeWithTag("syncBack").performClick()
        runOnIdle { manager.ticks = 0L }
        click("syncCompare-film")
        onNodeWithTag("syncPlayedPush").assertDoesNotExist()
        click("syncPlayedAdvanced")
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
        onNodeWithTag("episode-PLAYED-PULL-first").assertDoesNotExist()
        scroll("syncPlayedAdvanced").performClick()
        scroll("episodesSelect").performClick()
        scroll("episode-PLAYED-PULL-first").assertIsNotEnabled()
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
    fun musicImportShowsCreditsAndAllowsSkippingBeforeConfirmation() = runComposeUiTest {
        val manager = TestServer()
        val profile = ServerProfile("p", ServerKind.EMBY, "Home", "https://example.org", "server", "user", "reader")
        manager.profiles.value = listOf(profile)
        manager.connected.value = setOf(profile.id)
        manager.match = ImportMatch(
            RemoteItem("song", MediaKind.MUSIC, "Day", track = RemoteTrack("Singer", listOf("Guest"), "Release", number = 3)),
            MatchKind.NEW, emptyList(),
        )
        setContent { MomentlyTheme { ServerScreen(manager) {} } }

        fun click(tag: String) {
            waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
            }
            onNodeWithTag(tag).performScrollTo().performClick()
        }
        click("serverBrowse-p")
        click("serverView-library")
        click("serverSkip-song")
        onNodeWithText("Singer · Guest · Release", substring = true).assertExists()
        onNodeWithTag("serverList").performScrollToNode(hasTestTag("serverApply"))
        onNodeWithTag("serverApply").assertIsNotEnabled()
        assertTrue(manager.imports.isEmpty())
        onNodeWithTag("serverList").performScrollToNode(hasTestTag("serverCreate-song"))
        click("serverCreate-song")
        onNodeWithTag("serverList").performScrollToNode(hasTestTag("serverApply"))
        click("serverApply")
        waitForIdle()
        assertEquals(listOf(ImportChoice(manager.match.item, null, manager.match)), manager.imports)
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

    @Test
    fun rememberedSessionsAndReadOnlyChecksRequireOptIn() = runComposeUiTest {
        val manager = TestServer()
        val profile = ServerProfile("p", ServerKind.EMBY, "Home", "https://example.org", "server", "user", "reader")
        manager.profiles.value = listOf(profile)
        manager.connected.value = setOf(profile.id)
        manager.vaultAvailable = false
        setContent { MomentlyTheme { ServerScreen(manager) {} } }

        fun find(tag: String): SemanticsNodeInteraction {
            waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
            }
            return onNodeWithTag(tag)
        }
        fun click(tag: String) {
            find(tag).performScrollTo().assertIsEnabled().performClick()
        }

        click("serverSettings-p")
        find("settingsInterval").assertIsNotEnabled()
        click("settingsRemember")
        find("settingsConfirm").performClick()
        find("settingsNotice")
        assertEquals(SyncOptions(), manager.settings.options)
        assertTrue(manager.checks.isEmpty())
        find("settingsRun").assertIsDisplayed().assertIsEnabled().performClick()
        find("settingsLatest")
        assertEquals(listOf(SyncOptions()), manager.checks)

        runOnIdle { manager.vaultAvailable = true }
        click("settingsRemember")
        find("settingsConfirm").performClick()
        find("settingsForget")
        click("settingsInterval")
        click("settingsInterval-60")
        waitForIdle()
        assertEquals(SyncOptions(true, 0), manager.settings.options)
        find("settingsBack").performClick()
        find("settingsContinue").performClick()
        click("settingsSave")
        waitUntil(timeoutMillis = 10_000) { manager.settings.options.intervalMinutes == 60 }
        assertEquals(SyncOptions(true, 60), manager.settings.options)
        onNodeWithTag("settingsFavorites").assertDoesNotExist()
        onNodeWithTag("settingsWatched").assertDoesNotExist()
        assertEquals(1, manager.checks.size)
        runOnIdle { manager.pauseForTest = true }
        find("settingsRun").assertIsDisplayed().assertIsEnabled().performClick()
        find("settingsProgress")
        find("settingsProgressTotals")
        find("settingsStop").performClick()
        find("settingsHistory-0")
        find("settingsLatestTotals")
        assertTrue(manager.watchedPreviews.isEmpty())
        assertTrue(manager.selections.isEmpty())
        assertEquals(SyncOutcome.PAUSED, manager.settings.history.last().outcome)
        assertTrue(manager.directions.isEmpty())
        runOnIdle { manager.saved = manager.saved?.copy(conflict = true) }
        click("settingsConflicts")
        find("syncConflictsOnly").assertIsSelected()
        find("syncConflict-film")
        find("syncCompare-film")
        find("syncBack").performClick()
        find("settingsBack").performClick()
        runOnIdle { manager.connected.value = emptySet() }
        find("serverLogin-p")
        click("serverSettings-p")
        find("settingsInterval").assertTextContains("1 hour")
        click("settingsForget")
        find("settingsConfirm").performClick()
        find("settingsRemember").assertIsNotEnabled()
        assertFalse(manager.settings.options.remember)
        assertEquals(0, manager.settings.options.intervalMinutes)
    }

    @Test
    fun jellyfinPositionAndScoreEachRequireTheirOwnConfirmation() = runComposeUiTest {
        val manager = TestServer()
        val profile = ServerProfile("p", ServerKind.JELLYFIN, "Home", "https://example.org", "server", "user", "reader")
        manager.connected.value = setOf(profile.id)
        manager.saved = manager.saved?.copy(localRating = 17, localPositionTicks = 655_000_000L)
        manager.rating = 12
        manager.ticks = 0L
        setContent { MomentlyTheme { ServerSyncScreen(manager, profile) {} } }
        fun click(tag: String) {
            waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
            }
            onNodeWithTag(tag).performScrollTo().performClick()
        }

        click("syncCompare-film")
        onNodeWithTag("syncPositionLocal").assertTextContains("5.5", substring = true)
        click("syncPositionPull")
        onNodeWithTag("syncFieldWarning").assertExists()
        assertTrue(manager.fieldChanges.isEmpty())
        onNodeWithTag("syncConfirm").performClick()
        click("syncCompare-film")
        assertEquals(0L, manager.saved?.localPositionTicks)
        onNodeWithTag("syncRatingLocal").assertTextContains("8.5", substring = true)
        click("syncRatingPush")
        onNodeWithTag("syncFieldWarning").assertExists()
        assertEquals(12, manager.rating)
        onNodeWithTag("syncConfirm").performClick()
        runOnIdle {
            assertEquals(17, manager.rating)
            assertEquals(listOf(PlaybackField.POSITION to SyncDirection.PULL,
                PlaybackField.RATING to SyncDirection.PUSH), manager.fieldChanges)
            manager.rating = 0
            manager.ticks = 1_200_000_000L
        }
        click("syncCompare-film")
        click("syncPositionPush")
        onNodeWithTag("syncFieldWarning").assertExists()
        onNodeWithTag("syncConfirm").performClick()
        click("syncCompare-film")
        assertEquals(0L, manager.ticks)
        click("syncRatingPull")
        onNodeWithTag("syncConfirm").performClick()
        runOnIdle {
            assertEquals(0, manager.saved?.localRating)
            assertEquals(4, manager.reads)
            assertTrue(manager.directions.isEmpty())
        }
    }

    @Test
    fun verifiedEmbyPositionStillRequiresExplicitRiskAcknowledgement() = runComposeUiTest {
        val manager = TestServer()
        val profile = ServerProfile("p", ServerKind.EMBY, "Home", "https://example.org", "server", "user", "reader")
        manager.connected.value = setOf(profile.id)
        manager.saved = manager.saved?.copy(localPositionTicks = 120_000_000L)
        manager.played = false
        manager.ticks = 0L
        manager.embyPositionWrite = true
        setContent { MomentlyTheme { ServerSyncScreen(manager, profile) {} } }
        fun click(tag: String) {
            waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
            }
            onNodeWithTag(tag).performScrollTo().performClick()
        }
        click("syncCompare-film")
        onNodeWithTag("syncRatingPush").assertDoesNotExist()
        click("syncPositionPush")
        onNodeWithTag("syncConfirm").assertIsNotEnabled()
        assertTrue(manager.fieldChanges.isEmpty())
        click("syncEmbyConsent")
        onNodeWithTag("syncConfirm").assertIsEnabled().performClick()
        runOnIdle {
            assertEquals(listOf(PlaybackField.POSITION to SyncDirection.PUSH), manager.fieldChanges)
            assertEquals(false, manager.played)
        }
    }

    @Test
    fun embyMarkRequiresExperimentalConsentAndNeverOffersNumericWrites() = runComposeUiTest {
        val manager = TestServer()
        val profile = ServerProfile("p", ServerKind.EMBY, "Home", "https://example.org", "server", "user", "reader")
        manager.connected.value = setOf(profile.id)
        manager.saved = manager.saved?.copy(localRating = 14, localPlayed = true, localPositionTicks = 120_000_000L)
        manager.played = false
        manager.ticks = 0L
        manager.rating = 7
        setContent { MomentlyTheme { ServerSyncScreen(manager, profile) {} } }
        waitUntil(timeoutMillis = 10_000) {
            onAllNodes(hasTestTag("syncCompare-film") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        onNodeWithTag("syncCompare-film").performScrollTo().performClick()
        onNodeWithTag("syncRatingPush").assertDoesNotExist()
        onNodeWithTag("syncPositionPush").assertDoesNotExist()
        onNodeWithTag("syncPositionPull").assertExists()
        onNodeWithTag("syncPlayedAdvanced").performScrollTo().performClick()
        onNodeWithTag("syncPlayedPush").performScrollTo().performClick()
        onNodeWithTag("syncConfirm").assertIsNotEnabled()
        assertTrue(manager.playedChanges.isEmpty())
        onNodeWithTag("syncEmbyConsent").performScrollTo().performClick()
        onNodeWithTag("syncConfirm").assertIsEnabled().performClick()
        runOnIdle {
            assertEquals(listOf(SyncDirection.PUSH), manager.playedChanges)
            assertEquals(true, manager.played)
        }
    }

    @Test
    fun matchingNumbersRequireSeparateLinkConsentAndUnlinkDisablesPlaybackActions() = runComposeUiTest {
        val manager = TestServer()
        val profile = ServerProfile("p", ServerKind.JELLYFIN, "Home", "https://example.org", "server", "user", "reader")
        val binding = manager.saved!!.copy(remoteId = "show", ref = MediaRef(MediaKind.SERIES, "series"))
        manager.saved = binding
        manager.connected.value = setOf(profile.id)
        manager.firstLinked = false
        manager.firstEpisode = manager.firstEpisode.copy(positionTicks = 0)
        setContent { MomentlyTheme { EpisodeImportScreen(manager, profile, binding) {} } }
        fun scroll(tag: String): SemanticsNodeInteraction {
            onNodeWithTag("episodesList").performScrollToNode(hasTestTag(tag))
            return onNodeWithTag(tag).performScrollTo()
        }
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("episodesApply").fetchSemanticsNodes().isNotEmpty() }
        scroll("episodeNumberOnly-first").assertExists()
        onNodeWithTag("episode-POSITION-PULL-first").assertDoesNotExist()
        scroll("episodeLink-first").performClick()
        onNodeWithTag("episodeLinkLocal").assertTextContains("My episode", substring = true)
        onNodeWithTag("episodeLinkRemote").assertTextContains("First", substring = true)
        onNodeWithTag("episodeLinkCancel").performClick()
        assertTrue(manager.linkChanges.isEmpty())
        scroll("episodeLink-first").performClick()
        onNodeWithTag("episodeLinkConfirm").performClick()
        waitUntil(timeoutMillis = 10_000) { manager.episodeReads == 2 }
        scroll("episode-POSITION-PULL-first").assertIsEnabled()
        scroll("episodeUnlink-first").performClick()
        onNodeWithTag("episodeLinkConfirm").performClick()
        waitUntil(timeoutMillis = 10_000) { manager.episodeReads == 3 }
        scroll("episodeNumberOnly-first").assertExists()
        onNodeWithTag("episode-POSITION-PULL-first").assertDoesNotExist()
        runOnIdle {
            assertEquals(listOf(true, false), manager.linkChanges)
            assertTrue(manager.episodeChanges.isEmpty())
            assertTrue(manager.episodeSelections.isEmpty())
        }
    }

    @Test
    fun episodePositionReviewSkipsConflictsAndRequiresIndividualConfirmation() = runComposeUiTest {
        val manager = TestServer()
        val profile = ServerProfile("p", ServerKind.EMBY, "Home", "https://example.org", "server", "user", "reader")
        val binding = manager.saved!!.copy(remoteId = "show", ref = MediaRef(MediaKind.SERIES, "series"))
        manager.saved = binding
        manager.connected.value = setOf(profile.id)
        manager.firstEpisode = manager.firstEpisode.copy(positionTicks = 0)
        manager.episodeConflicts = setOf("regular")
        manager.localEpisodes += LocalEpisode(1, 2, false, 3)
        manager.localEpisodes += LocalEpisode(0, 1, false, 12)
        setContent { MomentlyTheme { EpisodeImportScreen(manager, profile, binding) {} } }
        fun scroll(tag: String): SemanticsNodeInteraction {
            onNodeWithTag("episodesList").performScrollToNode(hasTestTag(tag))
            return onNodeWithTag(tag).performScrollTo()
        }
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("episodesConflicts").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("episodesApply").assertDoesNotExist()
        scroll("episode-regular").assertIsNotEnabled()
        scroll("episodeConflict-regular").assertExists()
        scroll("episodesPositions").performClick()
        scroll("episodesPositionSummary").assertTextContains("1", substring = true)
        scroll("episodeSkip-first").performClick()
        scroll("episodesPositionSummary").assertTextContains("0", substring = true)
        scroll("episodesRestoreSkipped").performClick()
        scroll("episode-POSITION-PULL-first").performClick()
        onNodeWithTag("episode-POSITION-PUSH-first").assertDoesNotExist()
        onNodeWithTag("episodeWarning").assertExists()
        assertTrue(manager.episodeChanges.isEmpty())
        onNodeWithTag("episodeConfirm").performClick()
        waitUntil(timeoutMillis = 10_000) { manager.episodeReads == 2 }
        scroll("episodesPositionSummary").assertTextContains("0", substring = true)
        runOnIdle {
            assertEquals(listOf(PlaybackField.POSITION to SyncDirection.PULL), manager.episodeChanges)
            assertEquals(12, manager.localEpisodes.last().progressMinutes)
            assertTrue(manager.episodeSelections.isEmpty())
        }
    }

    @Test
    fun existingEpisodesRequireFreshReviewForEachPlaybackChange() = runComposeUiTest {
        val manager = TestServer()
        val profile = ServerProfile("p", ServerKind.JELLYFIN, "Home", "https://example.org", "server", "user", "reader")
        val binding = manager.saved!!.copy(remoteId = "show", ref = MediaRef(MediaKind.SERIES, "series"))
        manager.saved = binding
        manager.connected.value = setOf(profile.id)
        manager.firstEpisode = manager.firstEpisode.copy(positionTicks = 599_999_999L)
        setContent { MomentlyTheme { EpisodeImportScreen(manager, profile, binding) {} } }

        fun change(tag: String) {
            waitUntil(timeoutMillis = 10_000) {
                onAllNodesWithTag("episodesApply").fetchSemanticsNodes().isNotEmpty()
            }
            onNodeWithTag("episodesList").performScrollToNode(hasTestTag(tag))
            onNodeWithTag(tag).assertIsEnabled().performClick()
        }

        change("episode-POSITION-PULL-first")
        onNodeWithTag("episodeWarning").assertExists()
        onNodeWithTag("episodeCancel").performClick()
        assertTrue(manager.episodeChanges.isEmpty())
        change("episode-POSITION-PULL-first")
        onNodeWithTag("episodeConfirm").performClick()
        change("syncPlayedAdvanced")
        change("episode-PLAYED-PULL-first")
        assertEquals(0, manager.localEpisodes.first().progressMinutes)
        assertEquals(2, manager.episodeReads)
        onNodeWithTag("episodeConfirm").performClick()
        runOnIdle {
            assertEquals(3, manager.episodeReads)
            assertTrue(manager.localEpisodes.first().watched)
            manager.firstEpisode = manager.firstEpisode.copy(played = false, positionTicks = 600_000_000L)
        }
        onNodeWithTag("episodesRefresh").performClick()
        change("episode-POSITION-PUSH-first")
        onNodeWithTag("episodeWarning").assertExists()
        onNodeWithTag("episode-PLAYED-PUSH-first").assertDoesNotExist()
        onNodeWithTag("episodeConfirm").performClick()
        change("syncPlayedAdvanced")
        change("episode-PLAYED-PUSH-first")
        assertEquals(0L, manager.firstEpisode.positionTicks)
        onNodeWithTag("episodeConfirm").performClick()
        runOnIdle {
            assertEquals(true, manager.firstEpisode.played)
            assertEquals(6, manager.episodeReads)
            assertEquals(listOf(
                PlaybackField.POSITION to SyncDirection.PULL, PlaybackField.PLAYED to SyncDirection.PULL,
                PlaybackField.POSITION to SyncDirection.PUSH, PlaybackField.PLAYED to SyncDirection.PUSH,
            ), manager.episodeChanges)
            assertTrue(manager.episodeSelections.isEmpty())
        }
    }

    @Test
    fun conflictReviewFiltersOnlyFlaggedLinksAndNeedsExplicitResolution() = runComposeUiTest {
        val manager = TestServer()
        val profile = ServerProfile("p", ServerKind.JELLYFIN, "Home", "https://example.org", "server", "user", "reader")
        manager.connected.value = setOf(profile.id)
        // Both snapshots disagree with the local favorite. Only one has an unresolved conflict.
        manager.other = manager.saved!!.copy(remoteId = "other", ref = MediaRef(MediaKind.MOVIE, "other"),
            title = "Another movie", remoteTitle = "Un autre film")
        manager.saved = manager.saved?.copy(conflict = true)
        manager.remote = false
        setContent { MomentlyTheme { ServerSyncScreen(manager, profile, conflictsInitially = true) {} } }
        fun find(tag: String): SemanticsNodeInteraction {
            waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
            }
            return onNodeWithTag(tag)
        }
        find("syncConflictsOnly").assertIsSelected()
        find("syncConflict-film")
        onNodeWithTag("syncCompare-other").assertDoesNotExist()
        onNodeWithTag("syncQuery").performTextInput("Another")
        onNodeWithTag("syncConflict-film").assertDoesNotExist()
        onNodeWithTag("syncConflictsOnly").performClick()
        find("syncCompare-other")
        onNodeWithTag("syncConflictsOnly").performClick()
        onNodeWithTag("syncQuery").performTextClearance()
        find("syncCompare-film").performScrollTo().performClick()
        find("syncConfirmMatch").performScrollTo().performClick()
        assertEquals(1, manager.reads)
        assertTrue(manager.directions.isEmpty())
        assertEquals(true, manager.saved?.conflict)
        find("syncConfirm").performClick()
        find("syncNoConflicts")
        assertEquals(listOf(SyncDirection.PULL), manager.directions)
        assertEquals(false, manager.saved?.conflict)
        assertEquals(false, manager.saved?.localFavorite)
    }

    @Test
    fun manualWatchedControlsStayCollapsedUntilRequested() = runComposeUiTest {
        val manager = TestServer()
        val profile = ServerProfile("p", ServerKind.JELLYFIN, "Home", "https://example.org", "server", "user", "reader")
        manager.connected.value = setOf(profile.id)
        manager.saved = manager.saved!!.copy(localPlayed = true, localPositionTicks = 600_000_000L)
        manager.other = manager.saved!!.copy(remoteId = "show", ref = MediaRef(MediaKind.SERIES, "series"),
            title = "Series", localPlayed = null, localPositionTicks = null)
        manager.played = false
        manager.ticks = 0L
        setContent { MomentlyTheme { ServerSyncScreen(manager, profile) {} } }

        fun find(tag: String): SemanticsNodeInteraction {
            waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
            }
            return onNodeWithTag(tag)
        }

        find("syncQuery")
        onNodeWithTag("syncBindings").performScrollToNode(hasTestTag("syncCompare-film"))
        find("syncCompare-film").performScrollTo().performClick()
        find("syncPlayedAdvanced")
        onNodeWithTag("syncPlayedPush").assertDoesNotExist()
        onNodeWithText("Unwatched", substring = true).assertDoesNotExist()
        onNodeWithTag("syncPositionPush").assertExists()
        onNodeWithTag("syncBack").performClick()
        find("syncEpisodes-show").performScrollTo().performClick()
        find("syncPlayedAdvanced")
        onNodeWithTag("episodesList").performScrollToNode(hasTestTag("episode-first"))
        onNodeWithTag("episode-PLAYED-PULL-first").assertDoesNotExist()
        onNodeWithTag("episodesList").performScrollToNode(hasTestTag("syncPlayedAdvanced"))
        onNodeWithTag("syncPlayedAdvanced").performClick()
        onNodeWithTag("episodesList").performScrollToNode(hasTestTag("episode-PLAYED-PULL-first"))
        onNodeWithTag("episode-PLAYED-PULL-first").assertExists()
        assertTrue(manager.episodeChanges.isEmpty())
        assertTrue(manager.playedChanges.isEmpty())
        assertTrue(manager.checks.isEmpty())
    }

    @Test
    fun watchedPreviewCanSkipAllOrConfirmOnlyTheSelectedActions() = runComposeUiTest {
        val manager = TestServer()
        val profile = ServerProfile("p", ServerKind.EMBY, "Home", "https://example.org", "server", "user", "reader")
        manager.connected.value = setOf(profile.id)
        setContent { MomentlyTheme { SyncSettingsScreen(manager, profile, {}, {}) } }

        fun find(tag: String): SemanticsNodeInteraction {
            waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
            }
            return onNodeWithTag(tag)
        }
        fun open() {
            find("settingsWatchedPreview").performScrollTo().performClick()
            find("watchedTotal").assertTextContains("2", substring = true)
        }
        fun row(id: String): SemanticsNodeInteraction {
            onNodeWithTag("watchedList").performScrollToNode(hasTestTag("watched-" + id))
            return onNodeWithTag("watched-" + id)
        }

        open()
        row("film").assertIsOn().assertTextContains("Lost city")
        row("episode").assertIsOn().assertTextContains("First episode")
        find("watchedSkipAll").performClick()
        open()
        assertTrue(manager.selections.isEmpty())
        find("watchedReview").performClick()
        find("watchedWarning")
        find("watchedEmby")
        find("watchedCancel").performClick()
        assertTrue(manager.selections.isEmpty())
        row("episode").performClick()
        find("watchedReview").performClick()
        onNodeWithTag("watchedWarning").assertDoesNotExist()
        find("watchedConfirm").performClick()
        find("watchedResult")
        assertEquals(listOf(setOf("film")), manager.selections)

        find("watchedBack").performClick()
        runOnIdle { manager.failBatch = true }
        open()
        find("watchedReview").performClick()
        find("watchedConfirm").performClick()
        find("watchedError")
        onNodeWithTag("watchedReview").assertDoesNotExist()
        find("watchedRetry").performClick()
        find("watchedTotal")
        assertEquals(4, manager.watchedPreviews.size)
        find("watchedBack").performClick()
        find("settingsWatchedPreview")
        assertEquals(2, manager.selections.size)
        assertTrue(manager.checks.isEmpty())
    }

    @Test
    fun serverPosterNeedsAnExplicitPreviewAndConfirmation() {
        val folder = java.nio.file.Files.createTempDirectory("momently-server-poster")
        val library = app.momently.data.openMediaLibrary(folder.resolve("library.db"))
        try {
            val manager = TestServer()
            val profile = ServerProfile("p", ServerKind.JELLYFIN, "Home", "https://example.org", "server", "user", "reader")
            manager.connected.value = setOf(profile.id)
            val writes = mutableListOf<Artwork>()
            val store = object : EnrichmentStore by library.enrichment {
                override suspend fun setArtwork(ref: MediaRef, artwork: Artwork, role: ArtworkRole) {
                    assertEquals(ArtworkRole.COVER, role)
                    assertEquals(manager.saved?.ref, ref)
                    writes += artwork
                }
            }
            val files = object : BackupFiles, FontFiles by NoFontFiles {
                override suspend fun save(text: String, format: ExportFormat) = false
                override suspend fun open(): String? = null
                override suspend fun saveImage(bytes: ByteArray): Boolean = error("Unexpected image export")
                override suspend fun openImage(): ByteArray? = null
            }
            runComposeUiTest {
                setContent { WithMetadata(store, files) { ServerSyncScreen(manager, profile) {} } }
                fun waitFor(tag: String) {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
                    }
                }
                waitFor("syncPoster-film")
                assertEquals(0, manager.posterReads)
                onNodeWithTag("syncPoster-film").performScrollTo().performClick()
                waitFor("syncPosterPreview")
                onNodeWithTag("syncPosterApply").assertIsNotEnabled()
                onNodeWithTag("syncPosterCancel").performClick()
                assertFalse(manager.posterValid.value)
                onNodeWithTag("syncPoster-film").performScrollTo().performClick()
                waitFor("syncPosterPreview")
                runOnIdle { manager.posterValid.value = false }
                waitUntil(timeoutMillis = 10_000) {
                    onAllNodes(hasTestTag("syncPosterPreview")).fetchSemanticsNodes().isEmpty()
                }
                assertTrue(writes.isEmpty())
                onNodeWithTag("syncPoster-film").performScrollTo().performClick()
                waitFor("syncPosterConsent")
                onNodeWithTag("syncPosterConsent").performScrollTo().performClick()
                assertTrue(writes.isEmpty())
                onNodeWithTag("syncPosterApply").performClick()
                waitFor("syncPoster-film")
                assertEquals(3, manager.posterReads)
                assertEquals("p:film", writes.single().linkedId)
                assertEquals(null, writes.single().url)
            }
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun checkLibraryIsReadOnlyAndReopensTheSelectedPageWithNothingSelected() = runComposeUiTest {
        val manager = TestServer()
        val profile = ServerProfile("p", ServerKind.JELLYFIN, "Home", "https://example.org", "server", "user", "reader")
        manager.profiles.value = listOf(profile)
        manager.connected.value = setOf(profile.id)
        setContent { MomentlyTheme { ServerScreen(manager) {} } }
        fun click(tag: String) {
            waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
            }
            onNodeWithTag(tag).performScrollTo().performClick()
        }
        click("serverBrowse-p")
        click("serverDiscover-library")
        // The close action stays in the fixed dialog header, outside the scrolling results.
        onNodeWithTag("discoveryClose").assertIsDisplayed().performClick()
        onNodeWithTag("discoveryClose").assertDoesNotExist()
        assertTrue(manager.imports.isEmpty())
        assertTrue(manager.offsets.isEmpty())
        manager.discoveries.clear()
        click("serverDiscover-library")
        click("discoveryReview-1")
        onNodeWithTag("serverList").performScrollToNode(hasTestTag("serverSkip-show"))
        onNodeWithTag("serverSkip-show").assertIsSelected()
        assertEquals(listOf(0, 1), manager.discoveries)
        assertEquals(listOf(1), manager.offsets)
        onNodeWithTag("serverList").performScrollToNode(hasTestTag("serverApply"))
        onNodeWithTag("serverApply").assertIsNotEnabled()
        assertTrue(manager.imports.isEmpty())
        onNodeWithTag("serverList").performScrollToNode(hasTestTag("serverCreate-show"))
        click("serverCreate-show")
        onNodeWithTag("serverList").performScrollToNode(hasTestTag("serverApply"))
        click("serverApply")
        onNodeWithTag("serverReceipt").assertExists()
        assertEquals("show", manager.imports.single().item.id)
    }
}
