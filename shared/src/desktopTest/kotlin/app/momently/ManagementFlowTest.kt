package app.momently

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

@OptIn(ExperimentalTestApi::class)
class ManagementFlowTest {
    @Test
    fun removeOneListenUndoAndRestoreFromTrash() {
        val folder = Files.createTempDirectory("momently-remove-activity")
        val library = openMediaLibrary(folder.resolve("activity.db"))
        try {
            val listens = runBlocking {
                val song = library.music.addSong(SongDraft("Lake", "Glacier"))
                library.music.logListen(song, LocalDate(2025, 1, 20), "Earlier")
                library.music.logListen(song, LocalDate(2025, 1, 21), "Later")
                library.music.songs.first().single().listens
            }
            val event = listens.first().id
            val other = listens.last().id
            runComposeUiTest {
                setContent { App(library, NoDocuments) }
                fun await(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                fun remove() {
                    await("removeActivity-$event").performClick()
                    await("confirmActivityRemoval").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("activity-song-$event").fetchSemanticsNodes().isEmpty()
                    }
                    await("activity-song-$other").assertExists()
                }
                await("libraryRecords").performClick()
                await("removeActivity-$event").performClick()
                await("cancelActivityRemoval").performClick()
                remove()
                await("undoActivity").performClick()
                await("activity-song-$event")
                remove()
                await("removedActivity").performClick()
                await("restoreActivity-$event").performClick()
                waitUntil(timeoutMillis = 10_000) {
                    onAllNodesWithTag("restoreActivity-$event").fetchSemanticsNodes().isEmpty()
                }
                await("removedActivity").performClick()
                await("activity-song-$event")
                await("activity-song-$other")
            }
            assertEquals(listens, runBlocking { library.music.songs.first().single().listens })
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun batchRespectsFiltersAndRestoresActivityAcrossAllCategories() {
        val folder = Files.createTempDirectory("momently-manage")
        val path = folder.resolve("library.db")
        try {
            val library = openMediaLibrary(path)
            try {
                val film = runBlocking {
                    library.series.addSeries(SeriesDraft("River Street"))
                    library.music.addSong(SongDraft("River Road", "Foxtrot"))
                    library.games.saveGame(null, GameDraft("River Lake"))
                    library.movies.addMovie("River Hill", 2020, null, WatchDraft(LocalDate(2025, 1, 20)))
                }
                runComposeUiTest {
                    setContent { Box(Modifier.width(390.dp)) { App(library, NoDocuments) } }

                    fun await(tag: String): SemanticsNodeInteraction {
                        waitUntil(conditionDescription = tag, timeoutMillis = 10000) {
                            onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                        }
                        return onNodeWithTag(tag)
                    }
                    fun click(tag: String) { await(tag).performClick() }
                    fun save() {
                        click("manageConfirm")
                        await("manageDone")
                    }

                    click("libraryManage")
                    await("manage-$film").performClick()
                    await("manageQuery").performTextInput("Missing")
                    await("manageEmpty")
                    onNodeWithTag("manageMove").assertDoesNotExist()
                    click("manageBack")
                    click("librarySettings")
                    await("appearanceManage").performScrollTo().performClick()
                    await("manage-$film")
                    click("manageAll")
                    click("manageActions")
                    click("manageFavorite")
                    save()
                    click("manageAll")
                    click("manageActions")
                    click("manageTag")
                    await("manageConfirm").assertIsNotEnabled()
                    await("manageTagName").performTextInput("Shared")
                    save()
                    await("manageQuery").performTextInput("Shared")
                    click("manageAll")
                    click("manageMove")
                    click("manageCancel")
                    await("manage-$film").assertIsOn()
                    click("manageMove")
                    save()
                    await("manageEmpty")
                    assertTrue(runBlocking { library.management.entries.first() }.all { it.trashed })
                    click("manageTrash")
                    await("manage-$film")
                    click("manageAll")
                    click("manageRestore")
                    save()
                    await("manageEmpty")
                    click("manageLibrary")
                    await("manage-$film")
                }
            } finally {
                library.close()
            }
            val reopened = openMediaLibrary(path)
            try {
                runBlocking {
                    val records = reopened.management.entries.first()
                    assertEquals(4, records.size)
                    assertTrue(records.all { !it.trashed && it.favorite && it.tags == setOf("Shared") })
                    assertEquals(LocalDate(2025, 1, 20), reopened.movies.entries.first().single().watches.single().date)
                }
            } finally {
                reopened.close()
            }
        } finally {
            folder.toFile().deleteRecursively()
        }
    }
}
