package app.momently

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class TvMazeDifferencesTest {
    private val provider = ProviderId.TVMAZE

    @Test
    fun identifiesConflictsByIdentityAndSlotWithoutUsingTitlesAsIds() {
        fun local(number: Int, title: String, id: String? = null, show: String = "1") =
            SeriesEpisode("episode-$number", number, 0, emptyList(), title = title,
                origin = id?.let { EpisodeOrigin(provider, show, it) })
        val home = SeriesEntry("home", SeriesDraft("Home"), listOf(SeriesSeason("s1", 1, listOf(
            local(1, "Local edit", "10"), local(2, "Occupied"), local(3, "Manual"), local(4, ""),
            local(5, "Previous show", "50", "2"), local(6, "Local only", "60"),
            local(7, "", "70"), local(8, "Same title", "80"), local(9, "Match", "90"),
        ))))
        fun source(id: String, number: Int, title: String) = CatalogEpisode(id, 1, number, title, null)
        val catalog = EpisodeCatalog(provider, "1", listOf(
            source("10", 2, "New source title"), source("30", 3, "Alternate"), source("40", 4, "Placeholder"),
            source("50", 5, "Previous show"), source("70", 7, "Changed"), source("81", 8, "Same title"),
            source("90", 9, "Match"), source("91", 10, "Match"),
        ), 0)
        val result = TvMazeComparison(home, catalog)
        assertEquals(setOf("10", "30", "40", "50", "70", "81", "90"), result.protectedIds)
        assertEquals(setOf("10", "30", "50", "70", "81"), result.differences.keys)
        assertEquals(2, result.absent)
        val moved = result.differences.getValue("10")
        assertTrue(moved.numberChanged && moved.titleChanged)
        assertEquals("Local edit", moved.local.episode.title)
        assertEquals("Occupied", moved.occupiedBy?.episode?.title)
        assertTrue(result.differences.getValue("30").titleChanged)
        assertTrue(result.differences.getValue("50").identityChanged)
        assertTrue(result.differences.getValue("81").identityChanged)
    }

    @Test
    fun movedEpisodeShowsBothLocalEntriesAndOnlyNewNumbersCanBeAdded() {
        val dir = Files.createTempDirectory("momently-numbering")
        val library = openMediaLibrary(dir.resolve("library.db"))
        try {
            val shows = library.series
            val old = CatalogEpisode("12", 1, 1, "Pilot", null)
            val absent = CatalogEpisode("13", 1, 2, "Previous", null)
            val original = EpisodeCatalog(provider, "42", listOf(old, absent), 0)
            runBlocking {
                val id = shows.addSeries(SeriesDraft("Coast"))
                library.enrichment.link(MediaRef(MediaKind.SERIES, id),
                    MetadataCandidate(provider, "42", "Coast", "", "und", "https://www.tvmaze.com/shows/42"))
                shows.appendEpisodes(id, original, setOf("12", "13"))
                shows.saveEpisodeDetails(id, 1, 1, "Local edit", null)
                shows.recordEpisode(id, 1, 1, WatchDraft(null, "Private"))
                shows.saveProgress(id, 1, 1, 17)
                shows.saveEpisodeDetails(id, 2, 1, "Already here", null)
            }
            val service = object : MetadataService {
                override suspend fun search(provider: ProviderId, kind: MediaKind, query: String, language: String): List<MetadataCandidate> =
                    error("Unexpected search")
                override suspend fun download(source: ArtworkSource, url: String): Artwork = error("Unexpected image")
                override suspend fun episodes(provider: ProviderId, showId: String) = original.copy(episodes = listOf(
                    old.copy(season = 2, title = "Source edit"), CatalogEpisode("14", 2, 2, "New episode", null),
                ))
            }
            fun current() = runBlocking { shows.entries.first().single().seasons.flatMap { it.episodes } }
            val before = current()
            val sources = EntrySources(library.enrichment, service, NoDocuments)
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
                await("mazePreview").performClick()
                await("mazeDifferenceSummary").assertTextContains("1", substring = true)
                await("mazeAbsent").assertTextContains("1", substring = true)
                await("mazeEpisode-12").assertIsNotEnabled()
                    .assertTextContains("Source edit", substring = true)
                    .assertTextContains("Local edit", substring = true)
                    .assertTextContains("Already here", substring = true)
                await("mazeAll").performScrollTo().performClick()
                await("mazeReview").performScrollTo().performClick()
                await("mazeEpisode-14").assertExists()
                onNodeWithTag("mazeEpisode-12").assertDoesNotExist()
                assertEquals(before, current())
                await("mazeConfirm").performScrollTo().performClick()
                await("mazeDone")
            }
            val after = current()
            assertEquals(before, after.dropLast(1))
            assertEquals("New episode", after.last().title)
        } finally {
            library.close()
            dir.toFile().deleteRecursively()
        }
    }
}
