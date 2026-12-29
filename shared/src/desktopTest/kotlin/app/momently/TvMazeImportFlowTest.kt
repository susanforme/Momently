package app.momently

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class TvMazeImportFlowTest {
    @Test
    fun requestsOnlyAfterClickAndProtectsExistingRowsAndConfirmsOnlyOneSeason() {
        val folder = Files.createTempDirectory("momently-maze-flow")
        val library = openMediaLibrary(folder.resolve("shows.db"))
        try {
            val shows = library.series
            runBlocking {
                val id = shows.addSeries(SeriesDraft("Valley"))
                shows.saveProgress(id, 1, 1, 8)
                library.enrichment.link(MediaRef(MediaKind.SERIES, id),
                    MetadataCandidate(ProviderId.TVMAZE, "11", "Valley", "", "und", "https://www.tvmaze.com/shows/11"))
            }
            var requests = 0
            val service = object : MetadataService {
                override suspend fun search(provider: ProviderId, kind: MediaKind, query: String, language: String): List<MetadataCandidate> =
                    error("Unexpected search")
                override suspend fun download(source: ArtworkSource, url: String): Artwork = error("Unexpected download")
                override suspend fun episodes(provider: ProviderId, showId: String): EpisodeCatalog {
                    requests++
                    if (requests == 1) throw ProviderBusyException()
                    return EpisodeCatalog(provider, showId, listOf(
                        CatalogEpisode("101", 1, 1, "Keep", null),
                        CatalogEpisode("102", 1, 2, "Second", null),
                        CatalogEpisode("201", 2, 1, "Third", null),
                    ), 0)
                }
            }
            val sources = EntrySources(library.enrichment, service, NoDocuments)
            fun current() = runBlocking { shows.entries.first().single() }
            val initial = current()
            runComposeUiTest {
                setContent {
                    CompositionLocalProvider(LocalSources provides sources) {
                        MomentlyTheme {
                            val entries by shows.entries.collectAsState(emptyList())
                            entries.singleOrNull()?.let { TvMazeEpisodeAction(it, shows) {} }
                        }
                    }
                }
                fun await(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                fun click(tag: String) = await(tag).performScrollTo().performClick()
                await("mazePreview")
                assertEquals(0, requests)
                await("mazePreview").performClick()
                await("mazeError")
                click("mazeRetry")
                await("mazeEpisode-101").assertIsNotEnabled()
                await("mazeEpisode-102").assertIsOff()
                click("mazeAll")
                await("mazeEpisode-102").assertIsOn()
                click("mazeSeason-2")
                await("mazeEpisode-201").assertIsOff()
                await("mazeReview").assertIsNotEnabled()
                click("mazeEpisode-201")
                click("mazeReview")
                await("mazeConfirm")
                await("mazeSkip").performClick()
                assertEquals(initial, current())
                await("mazePreview").performClick()
                click("mazeAll")
                click("mazeReview")
                click("mazeBack")
                await("mazeEpisode-102").assertIsOn()
                click("mazeReview")
                assertEquals(initial, current())
                click("mazeConfirm")
                await("mazeDone")
                assertEquals(3, requests)
            }
            val show = current()
            val episodes = show.seasons.single().episodes
            assertEquals(initial.seasons.single().episodes.single(), episodes.first())
            assertEquals("Second", episodes.last().title)
            assertFalse(episodes.last().watched)
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }
}
