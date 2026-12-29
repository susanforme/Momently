package app.momently

import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.data.servers.openServers
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.flowOf

@OptIn(ExperimentalTestApi::class)
class UnavailableLinkTest {
    @Test
    fun keepCancelAndRetryDoNotUnlinkAndConfirmationUsesTheCheckedAccount() {
        val directory = Files.createTempDirectory("momently-unavailable")
        val library = openMediaLibrary(directory.resolve("library.db"))
        val delegate = openServers(library.servers)
        val owner = ServerProfile("profile", ServerKind.JELLYFIN, "Home", "https://example.org", "server", "user", "name")
        val row = ServerBinding(
            owner.id, "library", "film", MediaRef(MediaKind.MOVIE, "local"), "Movie", "Movie",
            false, false, false, 0L,
        )
        var pending: UnavailableLink? = null
        var missing = true
        var checks = 0
        var unlinks = 0
        val manager = object : ServerManager by delegate {
            override val connected = flowOf(setOf(owner.id))
            override suspend fun bindings(profile: ServerProfile) = if (unlinks == 0) listOf(row) else emptyList()
            override suspend fun compare(profile: ServerProfile, expected: ServerBinding): FavoriteReview {
                assertEquals(owner, profile)
                assertEquals(row, expected)
                assertNull(pending)
                checks++
                if (!missing) return FavoriteReview(expected, true, false, 0L)
                pending = UnavailableLink(expected)
                throw ServerFailure(ServerError.ITEM_UNAVAILABLE, pending)
            }
            override fun discardUnavailable(profile: ServerProfile, preview: UnavailableLink) {
                assertEquals(owner, profile)
                if (pending === preview) pending = null
            }
            override suspend fun unlinkUnavailable(profile: ServerProfile, preview: UnavailableLink) {
                assertEquals(owner, profile)
                assertSame(pending, preview)
                pending = null
                unlinks++
            }
            override suspend fun unlink(profile: ServerProfile, expected: ServerBinding) = fail("No offline fallback")
        }
        try {
            runComposeUiTest {
                setContent { MomentlyTheme { ServerSyncScreen(manager, owner) {} } }
                fun await(tag: String) {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
                    }
                }
                fun checkItem() {
                    await("syncCompare-film")
                    onNodeWithTag("syncCompare-film").performScrollTo().performClick()
                    await("unavailableKeep")
                }
                checkItem()
                onNodeWithTag("unavailableKeep").performClick()
                runOnIdle { assertNull(pending) }
                checkItem()
                onNodeWithTag("unavailableRemove").performScrollTo().performClick()
                onNodeWithTag("unavailableCancel").performClick()
                runOnIdle {
                    assertNotNull(pending)
                    missing = false
                }
                onNodeWithTag("unavailableRetry").performScrollTo().performClick()
                await("syncPush")
                onNodeWithTag("syncBack").performClick()
                runOnIdle {
                    assertNull(pending)
                    assertEquals(0, unlinks)
                    missing = true
                }
                checkItem()
                onNodeWithTag("unavailableRemove").performScrollTo().performClick()
                onNodeWithTag("unavailableConfirm").performClick()
                await("syncEmpty")
                runOnIdle {
                    assertEquals(4, checks)
                    assertEquals(1, unlinks)
                    assertNull(pending)
                }
            }
        } finally {
            delegate.close()
            library.close()
            directory.toFile().deleteRecursively()
        }
    }
}
