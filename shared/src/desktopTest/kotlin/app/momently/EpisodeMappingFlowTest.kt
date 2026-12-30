package app.momently

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class EpisodeMappingFlowTest {
    @Test
    fun reviewSplitDvdEpisodeThenUnlinkWithoutLosingPlayback() {
        val folder = Files.createTempDirectory("mapping-flow")
        val db = openMediaLibrary(folder.resolve("test.db"))
        try {
            val series = db.series
            val store = checkNotNull(series.mappings)
            val entry = runBlocking {
                val id = series.addSeries(SeriesDraft("Example"))
                series.saveProgress(id, 1, 1, 13)
                series.recordEpisode(id, 1, 2, WatchDraft(null, "Second part"))
                series.entries.first().single()
            }
            val episodes = entry.seasons.single().episodes
            runComposeUiTest {
                setContent {
                    MomentlyTheme {
                        val links by remember { store.observe(entry.id) }.collectAsState(emptyList())
                        MappingButton(entry, store, 1, links)
                    }
                }
                fun node(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                node("seriesMappings").performClick()
                node("mapEpisode").performTextInput("1")
                node("mapCompare").performClick()
                node("mapPick-" + episodes.first().id).assertIsOn()
                node("mapPick-" + episodes.last().id).performClick()
                node("mappingSelection").assertTextContains("S01E01 + S01E02", substring = true)
                node("mapSave").performClick()
                waitUntil(timeoutMillis = 10000) { onAllNodesWithTag("mapSave").fetchSemanticsNodes().isEmpty() }
                assertEquals(2, runBlocking { store.observe(entry.id).first().single().localEpisodeIds.size })
                node("seriesMappings").performClick()
                node("stableMapping-S1E1").assertExists()
                node("mapOrder-SPECIAL").performClick().assertIsSelected()
                onNodeWithTag("mapReview-S1E1").assertDoesNotExist()
                node("mapOrder-DVD").performClick().assertIsSelected()
                node("mappingRows").performScrollToNode(hasTestTag("mapReview-S1E1"))
                node("mapReview-S1E1").performClick()
                node("mapUnlink").performClick()
                node("mapUnlinkConfirm").performClick()
                waitUntil(timeoutMillis = 10000) { runBlocking { store.observe(entry.id).first().isEmpty() } }
                assertEquals(entry, runBlocking { series.entries.first().single() })
            }
        } finally {
            db.close()
            folder.toFile().deleteRecursively()
        }
    }
}
