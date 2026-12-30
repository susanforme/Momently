package app.momently

import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.data.servers.openServers
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class WatchedCoverageTest {
    @Test
    fun excludedRowsAndVerifiedCountStaySeparateAndRetryOnlyReads() {
        val folder = Files.createTempDirectory("momently-watched-coverage")
        val library = openMediaLibrary(folder.resolve("library.db"))
        val base = openServers(library.servers)
        val owner = ServerProfile("p", ServerKind.EMBY, "Home", "https://example.org", "server", "user", "reader")
        var confirmations = 0
        val manager = object : ServerManager by base {
            override suspend fun previewWatched(profile: ServerProfile): WatchedPreview {
                val rows = if (confirmations == 0) listOf(
                    WatchedSuggestion("one", "Movie", SyncDirection.PULL),
                    WatchedSuggestion("two", "Show", SyncDirection.PULL),
                ) else emptyList()
                return object : WatchedPreview(rows, mapOf(WatchedExclusion.UNMATCHED to 3)) {
                    override val verifiedCount get() = confirmations
                }
            }

            override suspend fun confirmWatched(
                profile: ServerProfile, preview: WatchedPreview, selectedIds: Set<String>,
            ): WatchedResult {
                confirmations++
                throw ServerFailure(ServerError.OFFLINE)
            }
        }
        try {
            runComposeUiTest {
                setContent { MomentlyTheme { WatchedPreviewScreen(manager, owner) {} } }
                fun await(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                await("watchedExcluded").assertTextContains("3", substring = true)
                await("watchedReview").performClick()
                await("watchedConfirm").performClick()
                await("watchedVerified").assertTextContains("1", substring = true)
                await("watchedRetry").performClick()
                await("watchedEmpty")
                await("watchedExcluded").assertTextContains("3", substring = true)
                onNodeWithTag("watchedVerified").assertDoesNotExist()
                onNodeWithTag("watchedReview").assertDoesNotExist()
                runOnIdle { assertEquals(1, confirmations) }
            }
        } finally {
            base.close()
            library.close()
            folder.toFile().deleteRecursively()
        }
    }
}
