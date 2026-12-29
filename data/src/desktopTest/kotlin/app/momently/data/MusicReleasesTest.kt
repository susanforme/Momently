package app.momently.data

import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

class MusicReleasesTest {
    @Test
    fun additionalAlbumsKeepOneSongAndOneHistoryAcrossRestartTrashAndRestore() = runBlocking {
        val dir = Files.createTempDirectory("momently-releases")
        val path = dir.resolve("library.db")
        var library = openMediaLibrary(path)
        try {
            val draft = SongDraft("Shore", "River", "Flood", 8, 19, true, "Private", disc = 1,
                collaborators = listOf("Ada", "Bob"))
            val id = library.music.addSong(draft)
            repeat(2) { library.music.logListen(id, LocalDate(2025, 1, 2), "Play $it") }
            val original = library.music.songs.first().single()
            library.music.addRelease(id, "Various Artists", " Summer ", 2, 1)
            library.music.addRelease(id, "River", "Summer")
            library.close()
            library = openMediaLibrary(path)
            val expanded = library.music.songs.first().single()
            assertEquals(original, expanded.copy(releases = emptyList()))
            assertEquals(3, expanded.allReleases.size)
            assertEquals(3, expanded.allReleases.map { it.albumId }.distinct().size)
            assertTrue(expanded.matches("Various"))
            assertTrue(expanded.matches("summer"))
            val compilation = expanded.releases.single { it.artist == "Various Artists" }
            assertEquals(2, compilation.disc)
            assertEquals(1, compilation.track)
            assertNotEquals(expanded.artistId, compilation.artistId)
            val ref = setOf(MediaRef(MediaKind.MUSIC, id))
            library.management.trash(ref)
            assertTrue(library.music.songs.first().isEmpty())
            assertFailsWith<IllegalStateException> { library.music.removeRelease(id, compilation) }
            assertFailsWith<IllegalStateException> { library.music.addRelease(id, "New", "Extra") }
            val backup = library.backup.exportJson()
            val restored = openMediaLibrary(dir.resolve("restored.db"))
            try {
                restored.backup.restore(backup)
                assertTrue(restored.music.songs.first().isEmpty())
                restored.management.restore(ref)
                assertEquals(expanded, restored.music.songs.first().single())
            } finally {
                restored.close()
            }
            library.management.restore(ref)
            assertEquals(expanded, library.music.songs.first().single())
            expanded.releases.forEach { library.music.removeRelease(id, it) }
            assertEquals(original, library.music.songs.first().single())
        } finally {
            library.close()
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun invalidStaleAndConflictingLinksCannotReplaceThePrimaryAlbumOrEraseMetadata() = runBlocking {
        val dir = Files.createTempDirectory("momently-release-flags")
        val library = openMediaLibrary(dir.resolve("library.db"))
        try {
            val music = library.music
            val draft = SongDraft("Dawn", "Ada", "Original", 1, genre = "Pop", collaborators = listOf("Bob"))
            val songId = music.addSong(draft)
            music.addRelease(songId, "Ada", "Live", 2, 4)
            val expected = music.songs.first().single()
            val extra = expected.releases.single()
            assertFailsWith<IllegalStateException> { music.addRelease(songId, "Ada", " Original ") }
            assertFailsWith<IllegalStateException> { music.addRelease(songId, "Ada", "Live", 3, 7) }
            assertFailsWith<IllegalStateException> { music.editSong(songId, draft.copy(title = "Changed", album = "Live")) }
            assertFailsWith<IllegalStateException> { music.removeRelease(songId, checkNotNull(expected.primaryRelease)) }
            assertFailsWith<IllegalStateException> { music.removeRelease(songId, extra.copy(track = 8)) }
            assertFailsWith<IllegalArgumentException> { music.addRelease(songId, "", "Hits") }
            assertFailsWith<IllegalArgumentException> { music.addRelease(songId, "Singer", "A\nB") }
            assertFailsWith<IllegalArgumentException> { music.addRelease(songId, "Singer", "Hits", 0) }
            assertFailsWith<IllegalArgumentException> { music.addRelease(songId, "Singer", "Hits", 1, -1) }
            assertEquals(expected, music.songs.first().single())
            music.editSong(songId, draft.copy(album = "", track = null))
            val single = music.songs.first().single()
            assertNull(single.albumId)
            assertEquals(extra, single.allReleases.single())
        } finally {
            library.close()
            dir.toFile().deleteRecursively()
        }
    }
}
