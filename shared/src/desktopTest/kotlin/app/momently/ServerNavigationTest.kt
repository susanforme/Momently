package app.momently

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class ServerNavigationTest {
    @Test
    fun compactMenuAndWideToolbarReachOfflineLinksAndLocalMarksPersist() {
        val folder = Files.createTempDirectory("momently-server-navigation")
        val path = folder.resolve("library.db")
        try {
            val library = openMediaLibrary(path)
            try {
                runBlocking {
                    library.movies.addMovie("The Crossing", 2021, null, null)
                    val profile = ServerProfile("home", ServerKind.JELLYFIN, "Home", "https://media.invalid", "host", "user", "reader")
                    val item = RemoteItem("show", MediaKind.SERIES, "Golden Valley", favorite = true)
                    val store = library.servers
                    store.save(profile)
                    val match = store.preview(profile.id, listOf(item)).single()
                    store.apply(profile.id, "shows", listOf(ImportChoice(item, null, match)))
                    val binding = store.bindings(profile.id).single()
                    val episode = RemoteEpisode("pilot", 1, 1, "Pilot", played = true, positionTicks = 4_300_000_000L)
                    store.addEpisodes(binding, listOf(episode))
                }

                runComposeUiTest {
                    val width = mutableStateOf(390.dp)
                    setContent {
                        Box(Modifier.fillMaxSize()) {
                            Box(Modifier.width(width.value)) { App(library, NoDocuments) }
                        }
                    }

                    fun await(tag: String): SemanticsNodeInteraction {
                        waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                            onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                        }
                        return onNodeWithTag(tag)
                    }

                    fun inspectOfflineSeries() {
                        await("libraryServers").performClick()
                        await("serverSync-home").performScrollTo().performClick()
                        await("syncEpisodes-show").assertIsNotEnabled()
                        onNodeWithTag("syncCompare-show").assertIsNotEnabled()
                        onNodeWithTag("syncUnlink-show").assertIsEnabled()
                        onNodeWithTag("syncBack").performClick()
                        await("serverBack").performClick()
                    }

                    await("libraryMore").performClick()
                    inspectOfflineSeries()
                    await("libraryMore")
                    runOnIdle { width.value = 960.dp }
                    await("libraryServers")
                    onNodeWithTag("libraryMore").assertDoesNotExist()
                    inspectOfflineSeries()

                    await("movieSeen").assertIsNotSelected().performScrollTo().performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodes(hasTestTag("movieSeen") and isSelected()).fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithTag("categorySeries").performClick()
                    await("clearEpisodeMark").performScrollTo().performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("clearEpisodeMark").fetchSemanticsNodes().isEmpty()
                    }
                }
            } finally {
                library.close()
            }

            val reopened = openMediaLibrary(path)
            try {
                runBlocking {
                    val movie = reopened.movies.entries.first().single()
                    assertTrue(movie.seenWithoutHistory)
                    assertTrue(movie.watches.isEmpty())
                    val series = reopened.series.entries.first().single()
                    val episode = series.seasons.single().episodes.single()
                    assertFalse(episode.watched)
                    assertEquals(7, episode.progressMinutes)
                    assertTrue(episode.watches.isEmpty())
                    assertEquals(series.id, reopened.servers.bindings("home").single().ref.id)
                }
            } finally {
                reopened.close()
            }
        } finally {
            folder.toFile().deleteRecursively()
        }
    }
}
