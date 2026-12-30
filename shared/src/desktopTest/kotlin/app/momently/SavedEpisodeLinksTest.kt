package app.momently

import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.data.servers.openServers
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class SavedEpisodeLinksTest {
    @Test
    fun disconnectedUserCanInspectAndRemoveOnlyTheConfirmedEpisode() {
        val folder = Files.createTempDirectory("momently-saved-links")
        val library = openMediaLibrary(folder.resolve("library.db"))
        val manager = openServers(library.servers)
        val profile = ServerProfile("p", ServerKind.EMBY, "Home", "https://example.org", "server", "user", "reader")
        try {
            val binding = runBlocking {
                library.servers.save(profile)
                val remote = RemoteItem("show", MediaKind.SERIES, "Show")
                library.servers.apply(profile.id, "library", listOf(ImportChoice(remote, null)))
                val show = manager.bindings(profile).single()
                library.servers.addEpisodes(show, listOf(
                    RemoteEpisode("pilot", 1, 1, "Pilot", true, 600_000_000),
                    RemoteEpisode("next", 1, 2, "Next", false, 0),
                ))
                show
            }
            val before = runBlocking { library.series.entries.first() }
            val rows = runBlocking { manager.savedEpisodeLinks(profile, binding).rows }
            runComposeUiTest {
                setContent { MomentlyTheme { ServerSyncScreen(manager, profile) {} } }
                fun await(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                fun remove(row: EpisodeIdentity) {
                    val tag = "savedEpisodeRemove-" + row.localId
                    await("savedEpisodesList").performScrollToNode(hasTestTag(tag))
                    await(tag).performScrollTo().performClick()
                }
                await("syncQuery")
                onNodeWithTag("syncBindings").performScrollToNode(hasTestTag("syncSavedEpisodes-show"))
                onNodeWithTag("syncSavedEpisodes-show").performScrollTo().assertIsEnabled().performClick()
                await("savedEpisodesQuery").performTextInput("pilot")
                remove(rows.first())
                await("savedEpisodeCancel").performClick()
                remove(rows.first())
                await("savedEpisodeConfirm").performClick()
                await("savedEpisodeRemoved")
                await("savedEpisodesQuery").performTextClearance()
                val other = "savedEpisodeRemove-" + rows.last().localId
                onNodeWithTag("savedEpisodesList").performScrollToNode(hasTestTag(other))
                await(other).assertExists()
                onNodeWithTag("savedEpisodeRemove-" + rows.first().localId).assertDoesNotExist()
            }
            runBlocking {
                assertEquals(rows.last(), manager.savedEpisodeLinks(profile, binding).rows.single())
                assertEquals(before, library.series.entries.first())
            }
        } finally {
            manager.close()
            library.close()
            folder.toFile().deleteRecursively()
        }
    }
}
