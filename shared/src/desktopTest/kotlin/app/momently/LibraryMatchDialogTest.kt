package app.momently

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class LibraryMatchDialogTest {
    private class Shows : MetadataService {
        val searches = CopyOnWriteArrayList<String>()

        override suspend fun search(provider: ProviderId, kind: MediaKind, query: String, language: String): List<MetadataCandidate> {
            check(provider == ProviderId.TVMAZE && kind == MediaKind.SERIES)
            searches.add(query)
            val ids = if (query == "Dark") listOf("41", "42") else listOf("51", "52")
            return ids.map { id ->
                MetadataCandidate(provider, id, query, "Series $id", "und", "https://www.tvmaze.com/shows/$id")
            }
        }

        override suspend fun download(source: ArtworkSource, url: String): Artwork = error("No poster offered")
    }

    @Test fun compactReviewLinksOnlyTheChosenSeries() = review(320, 640)
    @Test fun desktopReviewLinksOnlyTheChosenSeries() = review(1024, 768)

    private fun review(width: Int, height: Int) {
        val folder = Files.createTempDirectory("match-dialog")
        val library = openMediaLibrary(folder.resolve("library.db"))
        try {
            val (dark, lost) = runBlocking {
                listOf("Dark", "Lost").map { MediaRef(MediaKind.SERIES, library.series.addSeries(SeriesDraft(it))) }
            }
            val prefs = DataPreferences(object : AppearanceStore {
                override fun read(key: String): String? = null
                override fun write(key: String, value: String) = Unit
            })
            prefs.select(MediaKind.SERIES, listOf(ProviderId.TVMAZE))
            val shows = Shows()
            val state = LibraryMatcher(EntrySources(library.enrichment, shows, NoDocuments), prefs, "en")
            runDesktopComposeUiTest(width, height) {
                setContent {
                    CompositionLocalProvider(LocalShellCompact provides (width < 600)) {
                        MomentlyTheme { LibraryMatchDialog(state) {} }
                    }
                }
                onNodeWithTag("matchStart").assertIsDisplayed()
                assertTrue(shows.searches.isEmpty())
                onNodeWithTag("matchStart").performClick()
                fun awaitAction(tag: String) {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithTag(tag).performScrollTo().assertIsDisplayed().performClick()
                }
                waitUntil(timeoutMillis = 10_000) { state.processed == 2 && !state.running }
                assertEquals(0, state.linked)
                awaitAction("matchChoose-${dark.id}-TVMAZE-42")
                waitUntil(timeoutMillis = 10_000) { state.linked == 1 && !state.running }
                awaitAction("matchSkip-${lost.id}")
                waitUntil(timeoutMillis = 10_000) { state.skipped == 1 && !state.running }
                onNodeWithTag("matchClose").assertIsDisplayed().performClick()
            }
            assertEquals(listOf("Dark", "Lost"), shows.searches.sorted())
            runBlocking {
                assertEquals("42", library.enrichment.links(dark).first().single().externalId)
                assertTrue(library.enrichment.links(lost).first().isEmpty())
            }
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }
}
