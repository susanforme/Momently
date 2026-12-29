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

        override suspend fun views(profile: ServerProfile) = listOf(ServerView("library", "Library"))

        override suspend fun preview(profile: ServerProfile, view: ServerView, offset: Int): ImportPage {
            if (offset == 0) return ImportPage(listOf(match), 1)
            assertEquals(1, offset)
            val show = RemoteItem("show", MediaKind.SERIES, "The lakes")
            return ImportPage(listOf(ImportMatch(show, MatchKind.NEW, emptyList())), null)
        }

        override suspend fun importItems(
            profile: ServerProfile, view: ServerView, choices: List<ImportChoice>,
        ): ImportResult {
            imports = choices
            val new = choices.count { it.localId == null }
            return ImportResult(new, choices.size - new, 0)
        }

        var saved: ServerBinding? = ServerBinding(
            "p", "library", "film", MediaRef(MediaKind.MOVIE, "target"), "Lost city", "La ciudad",
            localFavorite = false, remoteFavorite = true, played = false, positionTicks = null,
        )
        var remote = true
        var failNext = false
        var reads = 0
        val directions = mutableListOf<SyncDirection>()

        override suspend fun bindings(profile: ServerProfile) = listOfNotNull(saved)
        override suspend fun unlink(profile: ServerProfile, expected: ServerBinding) {
            assertEquals(saved, expected)
            saved = null
        }

        override suspend fun compare(profile: ServerProfile, expected: ServerBinding): FavoriteReview {
            assertEquals(saved, expected)
            reads++
            return FavoriteReview(expected, remote, null, null)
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
}
