package app.momently.data

import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

class MusicCatalogTest {
    @Test
    fun independentAlbumsAndPeopleSurviveReopenWithoutInferringRecordingHistory() = runBlocking {
        val home = Files.createTempDirectory("music-catalog")
        val file = home.resolve("music.db")
        val first = openMediaLibrary(file)
        val day = LocalDate(2023, 2, 5)
        try {
            val music = first.music
            val artist = music.saveArtist(null, ArtistDraft("Echo", aliases = listOf("回声"), source = "Q18"))
            val second = music.saveArtist(null, ArtistDraft("Echo", bio = "Another performer"))
            val original = music.saveAlbum(null, AlbumDraft("Rain", artist, "LP", 0, true, "Notes"))
            val deluxe = music.saveAlbum(null, AlbumDraft("Rain", artist, "Deluxe"))
            val other = music.saveAlbum(null, AlbumDraft("Rain", second, "LP"))
            assertTrue(music.songs.first().isEmpty())
            val listen = music.saveAlbumListen(original, null, day, "Complete")
            val draft = SongDraft("Water", "Echo", "Rain", 1, 16, disc = 2, collaborators = listOf("Guest"))
            assertFails { music.addSong(draft) }
            assertFails { music.saveRecording(null, draft, RecordingSelection(second, original)) }
            val song = music.saveRecording(null, draft, RecordingSelection(artist, deluxe))
            music.attachRelease(song, "Echo", "Rain", 3, 9, RecordingSelection(artist, original))
            assertEquals(original, music.songs.first().single().releases.single().albumId)
            music.logListen(song, day, "Single")
            music.editSong(song, draft.copy(note = "Edited"))
            assertEquals(deluxe, music.songs.first().single().albumId)
            val guest = music.songs.first().single().collaboratorIds.single()
            music.saveRecording(song, draft, RecordingSelection(second, other))
            assertEquals(second, music.songs.first().single().artistId)
            assertEquals(guest, music.songs.first().single().collaboratorIds.single())
            music.setAlbumListenTrashed(listen, true)
            assertEquals(listen, music.albums.first().single { it.id == original }.removedListens.single().id)
            music.setAlbumListenTrashed(listen, false)
            music.setAlbumTrashed(original, true)
            assertFails { music.saveAlbumListen(original, null, day, "Invalid") }
            music.setAlbumTrashed(original, false)
            music.saveArtist(artist, ArtistDraft("Echo", aliases = listOf("回声"), avatar = song, source = "Q18"))
            music.saveAlbum(deluxe, AlbumDraft("Rain", artist, "Deluxe edition"))
        } finally { first.close() }
        val reopened = openMediaLibrary(file)
        try {
            val music = reopened.music
            val song = music.songs.first().single()
            assertEquals("Single", song.listens.single().note)
            val people = music.artists.first().filter { it.name == "Echo" }
            assertEquals(2, people.size)
            assertEquals(song.id, people.single { it.source == "Q18" }.avatar)
            assertEquals(listOf("回声"), people.single { it.source == "Q18" }.aliases)
            val albums = music.albums.first()
            assertEquals(3, albums.size)
            val album = albums.single { it.favorite }
            assertNotEquals(song.artistId, album.artistId)
            assertEquals("Notes", album.review)
            assertEquals(0, album.rating)
            assertEquals("Complete", album.listens.single().note)
            assertNull(albums.single { it.id == song.albumId }.rating)
            assertEquals(1, albums.sumOf { it.listens.size })
        } finally {
            reopened.close()
            home.toFile().deleteRecursively()
        }
    }
}
