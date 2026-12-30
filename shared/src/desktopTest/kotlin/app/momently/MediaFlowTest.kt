package app.momently

import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.data.openMediaLibrary
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

@OptIn(ExperimentalTestApi::class)
class MediaFlowTest {
    @Test
    fun gameSessionEpisodeAndListenSurviveRelaunch() {
        val folder = Files.createTempDirectory("momently-media")
        val path = folder.resolve("journal.db")
        val day = LocalDate(2024, 2, 29)
        try {
            val library = openMediaLibrary(path)
            try {
                runComposeUiTest {
                    setContent { App(library, NoDocuments) }

                    fun awaitTag(tag: String, present: Boolean = true) {
                        waitUntil(conditionDescription = "$tag present = $present", timeoutMillis = 10_000) {
                            onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() == present
                        }
                    }

                    fun click(tag: String) {
                        awaitTag(tag)
                        onNodeWithTag(tag).performClick()
                    }

                    fun save() {
                        onNodeWithTag("saveEntry").assertIsEnabled().performScrollTo().performClick()
                        awaitTag("saveEntry", present = false)
                    }

                    click("categoryGames")
                    click("addEntry")
                    click("addManual")
                    onNodeWithTag("gameTitle").performTextInput("Ocean Road")
                    save()
                    click("gameLog")
                    onNodeWithTag("gameDay").performTextReplacement(day.toString())
                    onNodeWithTag("gameDuration").performTextInput("45")
                    save()

                    click("gameSessionEdit")
                    onNodeWithTag("gameDuration").performTextReplacement("55")
                    save()

                    click("entryBack")
                    click("categorySeries")
                    click("addEntry")
                    click("addManual")
                    onNodeWithTag("seriesTitle").performTextInput("Ocean Tales")
                    save()
                    click("seriesLog")
                    onNodeWithTag("seriesEpisode").performTextReplacement("3")
                    onNodeWithTag("seriesDate").performTextReplacement(day.toString())
                    save()

                    if (onAllNodesWithTag("seriesTabHistory").fetchSemanticsNodes().isNotEmpty()) {
                        onNodeWithTag("seriesTabHistory").performScrollTo().performClick()
                    }
                    awaitTag("episodeWatchEdit")
                    onNodeWithTag("episodeWatchEdit").performScrollTo().performClick()
                    onNodeWithTag("episodeWatchNote").performTextInput("Finale")
                    save()

                    click("entryBack")
                    click("categoryMusic")
                    click("musicSongs")
                    click("addEntry")
                    click("addManual")
                    onNodeWithTag("musicTitle").performTextInput("Ocean Air")
                    onNodeWithTag("musicArtist").performTextInput("Pacific")
                    save()
                    click("musicListen")
                    onNodeWithTag("listenDay").performTextReplacement(day.toString())
                    save()
                    click("listenEdit")
                    onNodeWithTag("listenNote").performTextInput("Acoustic")
                    save()
                }
            } finally {
                library.close()
            }

            val reopened = openMediaLibrary(path)
            try {
                runBlocking {
                    val game = reopened.games.games.first().single()
                    assertEquals("Ocean Road", game.details.title)
                    assertEquals(55L, game.totalMinutes)
                    assertEquals(day, game.sessions.single().date)
                    val song = reopened.music.songs.first().single()
                    assertEquals("Ocean Air", song.details.title)
                    assertEquals("Pacific", song.details.artist)
                    assertEquals(day, song.listens.single().date)
                    assertEquals("Acoustic", song.listens.single().note)
                    val show = reopened.series.entries.first().single()
                    assertEquals("Ocean Tales", show.details.title)
                    val episode = show.seasons.single().episodes.single()
                    assertEquals(3, episode.number)
                    assertEquals(day, episode.watches.single().date)
                    assertEquals("Finale", episode.watches.single().note)
                }
            } finally {
                reopened.close()
            }
        } finally {
            folder.toFile().deleteRecursively()
        }
    }
}
