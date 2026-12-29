package app.momently.data

import app.momently.media.SongDraft
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate

class MusicStoreTest {
    @Test
    fun albumEditsAndRepeatedListensSurviveReopen() = runTest {
        val folder = Files.createTempDirectory("momently-music")
        val path = folder.resolve("library.db")
        try {
            val day = LocalDate(2025, 12, 1)
            val single = SongDraft("入夜", "群山")
            val album = single.copy(album = "晚霞", track = 1, rating = 17, favorite = true, note = "推荐")
            val other = album.copy(title = "暮色", track = 2)
            val first = openMovieLibrary(path)
            val id = try {
                val music = first.music
                val id = music.addSong(single)
                assertEquals(single, music.songs.first().single().details)
                assertFailsWith<IllegalArgumentException> {
                    music.logListen(id, LocalDate(9999, 12, 31), "future")
                }
                music.logListen(id, day, "first")
                music.logListen(id, day, "second")
                music.editSong(id, album)
                music.addSong(other)
                assertFailsWith<IllegalArgumentException> { music.editSong(id, single.copy(track = 1)) }
                assertFailsWith<IllegalArgumentException> { music.addSong(album.copy(rating = 21)) }
                id
            } finally {
                first.close()
            }

            val second = openMovieLibrary(path)
            try {
                val songs = second.music.songs.first()
                assertEquals(2, songs.size)
                val song = songs.single { it.id == id }
                assertEquals(album, song.details)
                assertTrue(song.matches("晚霞"))
                assertTrue(song.matches(" SECOND "))
                assertEquals(listOf("second", "first"), song.listens.map { it.note })
                assertEquals(2, song.listens.map { it.id }.distinct().size)
                assertTrue(song.listens.all { it.date == day })
                second.music.editSong(id, single)
                assertEquals(setOf(single, other), second.music.songs.first().map { it.details }.toSet())
            } finally {
                second.close()
            }
        } finally {
            folder.toFile().deleteRecursively()
        }
    }
}
