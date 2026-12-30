package app.momently

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlin.time.Clock
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn

@OptIn(ExperimentalTestApi::class)
class MusicListeningTest {
    @Test
    fun repeatedAlbumAndSongListensHaveIndependentHistoryAndReviews() {
        val dir = Files.createTempDirectory("music-listens")
        val path = dir.resolve("library.db")
        try {
            val library = openMediaLibrary(path)
            val music = library.music
            val today = Clock.System.todayIn(TimeZone.currentSystemDefault())
            try {
                val (album, song) = runBlocking {
                    val artist = music.saveArtist(null, ArtistDraft("Echo"))
                    val album = music.saveAlbum(null, AlbumDraft("Rain", artist, "LP", review = "Album review"))
                    val track = music.addSong(SongDraft("Blue", "Echo", "Rain", 1, note = "Song review"))
                    music.addSong(SongDraft("Green", "Echo", "Rain", 2))
                    album to track
                }
                runDesktopComposeUiTest(390, 844) {
                    var target by mutableStateOf<OpenEntry?>(null)
                    target = OpenEntry("album:$album") { target = null }
                    setContent {
                        CompositionLocalProvider(LocalShellCompact provides true) {
                            WithMetadata(library.enrichment, NoDocuments) { MusicShelf(music, target) }
                        }
                    }
                    fun await(tag: String): SemanticsNodeInteraction {
                        waitUntil(conditionDescription = tag, timeoutMillis = 10000) {
                            onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                        }
                        return onNodeWithTag(tag)
                    }
                    fun click(tag: String) = await(tag).apply { if (!isDisplayed()) performScrollTo() }.performClick()
                    fun save() {
                        click("saveEntry")
                        waitUntil(timeoutMillis = 10000) { onAllNodesWithTag("saveEntry").fetchSemanticsNodes().isEmpty() }
                    }
                    fun count(tag: String, count: Int) {
                        waitUntil(conditionDescription = tag, timeoutMillis = 10000) {
                            onAllNodes(hasTestTag(tag) and hasText(count.toString())).fetchSemanticsNodes().isNotEmpty()
                        }
                    }
                    click("albumProfileTab")
                    count("albumHistory", 0)
                    click("logAlbum")
                    await("albumListenDay").assertTextContains(today.toString())
                    save()
                    count("albumHistory", 1)
                    click("logAlbum")
                    await("repeatListen")
                    await("albumListenNote").performTextInput("Full play")
                    save()
                    count("albumHistory", 2)
                    val listen = runBlocking { music.albums.first().single().listens.single { it.note == "Full play" } }
                    click("albumListenEdit-" + listen.id)
                    await("albumListenDay").performTextReplacement("2024-02-30")
                    await("saveEntry").assertIsNotEnabled()
                    await("albumListenDay").performTextReplacement("2024-02-29")
                    await("albumListenNote").performTextReplacement("On vinyl")
                    save()
                    count("albumHistory", 2)
                    click("albumHistory")
                    onNodeWithTag("albumListen-" + listen.id).assertDoesNotExist()
                    click("albumHistory")
                    await("albumListen-" + listen.id).assertTextContains("On vinyl", substring = true)
                    runBlocking { music.setAlbumListenTrashed(listen.id, true) }
                    count("albumHistory", 1)
                    count("removedAlbumHistory", 1)
                    onNodeWithTag("albumListen-" + listen.id).assertDoesNotExist()
                    click("removedAlbumHistory")
                    await("albumListen-" + listen.id).assertTextContains("On vinyl", substring = true)
                    runBlocking { music.setAlbumListenTrashed(listen.id, false) }
                    count("albumHistory", 2)
                    onNodeWithTag("removedAlbumHistory").assertDoesNotExist()
                    assertTrue(runBlocking { music.songs.first().all { it.listens.isEmpty() } })
                    runOnIdle { target = OpenEntry(song) { target = null } }
                    count("musicHistory", 0)
                    repeat(4) { previous ->
                        click("musicListen")
                        await("listenDay").assertTextContains(today.toString())
                        if (previous > 0) await("repeatListen")
                        save()
                        count("musicHistory", previous + 1)
                    }
                    onAllNodesWithTag("listenEdit").assertCountEquals(3)
                    click("musicMoreHistory")
                    onAllNodesWithTag("listenEdit").assertCountEquals(4)
                    onAllNodesWithTag("listenEdit")[0].performScrollTo().performClick()
                    await("listenNote").performTextInput("Acoustic")
                    save()
                    click("musicHistory")
                    onAllNodesWithTag("listenEdit").assertCountEquals(0)
                    await("songReview").assertTextEquals("Song review")
                }
            } finally { library.close() }
            val reopened = openMediaLibrary(path)
            try {
                runBlocking {
                    val album = reopened.music.albums.first().single()
                    assertEquals("Album review", album.review)
                    assertEquals(2, album.listens.map { it.id }.distinct().size)
                    assertEquals(LocalDate(2024, 2, 29), album.listens.single { it.note == "On vinyl" }.date)
                    assertEquals(today, album.listens.single { it.note.isEmpty() }.date)
                    val songs = reopened.music.songs.first()
                    assertTrue(songs.single { it.details.title == "Green" }.listens.isEmpty())
                    val song = songs.single { it.details.title == "Blue" }
                    assertEquals("Song review", song.details.note)
                    assertEquals(4, song.listens.map { it.id }.distinct().size)
                    assertTrue(song.listens.all { it.date == today })
                    assertEquals(1, song.listens.count { it.note == "Acoustic" })
                }
            } finally { reopened.close() }
        } finally { dir.toFile().deleteRecursively() }
    }
}
