package app.momently

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class ReviewFocusTest {
    private val controls = DesktopWindowControls(DesktopPlatform.Linux, false, {}, {}, {}) {}

    private fun withLibrary(test: (MediaLibrary) -> Unit) {
        val dir = Files.createTempDirectory("momently-review-focus")
        val library = openMediaLibrary(dir.resolve("library.db"))
        try { test(library) } finally {
            library.close()
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun selectionFocusMovesToCancelAndReturnsOnCancelAndEscape() = withLibrary { library ->
        runComposeUiTest {
            setContent {
                CompositionLocalProvider(LocalDesktopWindow provides controls) {
                    MomentlyTheme { BackupScreen(library.backup, NoDocuments) { error("Unexpected exit") } }
                }
            }
            onNodeWithTag("backupBack").assertIsFocused()
            onNodeWithTag("backupChoose").performScrollTo().performClick()
            onNodeWithTag("backupSelectionCancel").assertIsFocused().performClick()
            onNodeWithTag("backupChoose").assertIsFocused().performClick()
            onNodeWithTag("backupSelectionCancel").assertIsFocused().performKeyInput { pressKey(Key.Escape) }
            onNodeWithTag("backupChoose").assertIsFocused()
        }
    }

    @Test
    fun reviewAnnouncesSelectionAndFocusNeverDefaultsToTheCommitButton() = withLibrary { library ->
        val series = runBlocking {
            val id = library.series.addSeries(SeriesDraft("East"))
            library.enrichment.link(MediaRef(MediaKind.SERIES, id),
                MetadataCandidate(ProviderId.TVMAZE, "42", "East", "", "und", "https://www.tvmaze.com/shows/42"))
            library.series.entries.first().single()
        }
        val service = object : MetadataService {
            override suspend fun search(provider: ProviderId, kind: MediaKind, query: String, language: String): List<MetadataCandidate> =
                error("Unexpected search")
            override suspend fun download(source: ArtworkSource, url: String): Artwork = error("Unexpected image")
            override suspend fun episodes(provider: ProviderId, showId: String) = EpisodeCatalog(
                provider, showId, listOf(CatalogEpisode("201", 2, 1, "Next", null)), 0,
            )
        }
        val sources = EntrySources(library.enrichment, service, NoDocuments)
        runComposeUiTest {
            setContent {
                CompositionLocalProvider(LocalDesktopWindow provides controls, LocalSources provides sources) {
                    MomentlyTheme { TvMazeEpisodeAction(series, library.series) { error("Unexpected import") } }
                }
            }
            fun await(tag: String): SemanticsNodeInteraction {
                waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                    onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                }
                return onNodeWithTag(tag)
            }
            await("mazePreview").performClick()
            await("mazeAll").performScrollTo().performClick()
            await("mazeReview").performScrollTo().performClick()
            await("mazeCount").assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
                .assertTextContains("1", substring = true)
            await("mazeConfirm").assertIsNotFocused()
            await("mazeBack").assertIsFocused().performClick()
            await("mazeReview").assertIsFocused()
            await("mazeEpisode-201").assertIsOn()
            await("mazeSkip").performClick()
        }
        assertEquals(series, runBlocking { library.series.entries.first().single() })
    }
}
