package app.momently.data

import app.momently.media.*
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

class MusicDetailsTest {
    private suspend fun <T> Path.useLibrary(block: suspend MediaLibrary.() -> T): T {
        val library = openMediaLibrary(this)
        return try { library.block() } finally { library.close() }
    }

    @Test
    fun orderedGuestsShareArtistIdentityAndNeverMultiplyListeningEvents() = runBlocking {
        val folder = Files.createTempDirectory("momently-credits")
        val path = folder.resolve("library.db")
        try {
            val original = SongDraft("Evening", "River", "Tides", 1, genre = "Dream pop", disc = 2,
                collaborators = listOf("B, B", "Ada"))
            val (id, guestId) = path.useLibrary {
                val guest = music.addSong(SongDraft("Solo", "Ada"))
                val track = music.addSong(original)
                repeat(2) { music.logListen(track, LocalDate(2024, 3, 1), "Listen $it") }
                track to music.songs.first().single { it.id == guest }.artistId
            }
            val revised = original.copy(genre = "Pop", disc = 3, collaborators = listOf("Ada", "B, B"))
            path.useLibrary {
                val song = music.songs.first().single { it.id == id }
                assertEquals(original, song.details)
                assertEquals(guestId, song.collaboratorIds.last())
                assertEquals(2, song.listens.size)
                assertTrue(song.matches("Dream"))
                assertTrue(song.matches("B, B"))
                for (invalid in listOf(
                    original.copy(disc = 0), original.copy(disc = 1, album = "", track = null),
                    original.copy(genre = "Bad\nGenre"), original.copy(collaborators = listOf("Ada", " Ada ")),
                    original.copy(collaborators = listOf("River")), original.copy(collaborators = listOf("")),
                    original.copy(collaborators = List(MAX_MUSIC_CREDITS + 1) { "Guest $it" }),
                )) {
                    assertFailsWith<IllegalArgumentException> { music.editSong(id, invalid) }
                }
                assertEquals(song, music.songs.first().single { it.id == id })
                music.editSong(id, revised)
                val updated = music.songs.first().single { it.id == id }
                assertEquals(song.collaboratorIds.reversed(), updated.collaboratorIds)
                assertEquals(song.artistId, updated.artistId)
                assertEquals(song.albumId, updated.albumId)
                assertEquals(song.listens, updated.listens)
                management.trash(setOf(MediaRef(MediaKind.MUSIC, id)))
                assertEquals(1, music.songs.first().size)
            }
            path.useLibrary {
                management.restore(setOf(MediaRef(MediaKind.MUSIC, id)))
                assertEquals(revised, music.songs.first().single { it.id == id }.details)
                music.editSong(id, SongDraft("Now solo", "River"))
                val solo = music.songs.first().single { it.id == id }
                assertEquals(SongDraft("Now solo", "River"), solo.details)
                assertTrue(solo.collaboratorIds.isEmpty())
                assertEquals(2, solo.listens.size)
            }
        } finally {
            folder.toFile().deleteRecursively()
        }
    }
}
