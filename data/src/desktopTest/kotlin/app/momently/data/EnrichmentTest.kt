package app.momently.data

import app.momently.media.*
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class EnrichmentTest {
    private val wiki = MetadataCandidate(
        ProviderId.WIKIDATA, "Q42", "External title", "Description", "en", "https://www.wikidata.org/wiki/Q42",
    )
    private val maze = MetadataCandidate(
        ProviderId.TVMAZE, "42", "Show", "", "en", "https://www.tvmaze.com/shows/42", "https://example.org/show.jpg",
    )
    private val remote = Artwork(ArtworkSource.URL, "https://example.org/cover.jpg", 240, 320, byteArrayOf(1, 2, 3))
    private val file = Artwork(ArtworkSource.FILE, null, 800, 600, ByteArray(1_200_017) { (it / 17).toByte() })

    private fun withDatabase(block: suspend (Path) -> Unit) = runBlocking {
        val folder = Files.createTempDirectory("momently-enrichment")
        try {
            block(folder.resolve("library.db"))
        } finally {
            folder.toFile().deleteRecursively()
        }
    }

    private suspend fun <T> Path.useLibrary(block: suspend MediaLibrary.() -> T): T {
        val library = openMediaLibrary(this)
        return try {
            library.block()
        } finally {
            library.close()
        }
    }

    @Test
    fun linksAreScopedByKindEditionAndProviderWithoutChangingPersonalData() = withDatabase { path ->
        val game = path.useLibrary {
            val game = MediaRef(MediaKind.GAME, games.saveGame(null, GameDraft("My name", "PC", notes = "Private")))
            val other = MediaRef(MediaKind.GAME, games.saveGame(null, GameDraft("My name", "Switch")))
            val movie = MediaRef(MediaKind.MOVIE, movies.addMovie("My title", null, 15, WatchDraft(null, "Private")))
            val before = games.games.first()
            for (ref in listOf(game, other, movie)) enrichment.link(ref, wiki)
            assertFailsWith<IllegalArgumentException> { enrichment.link(game.copy(kind = MediaKind.MOVIE), wiki) }
            enrichment.unlink(other, wiki.provider)
            assertTrue(enrichment.links(other).first().isEmpty())
            assertEquals(listOf(wiki), enrichment.links(movie).first())
            assertEquals(before, games.games.first())
            game
        }
        path.useLibrary {
            assertEquals(listOf(wiki), enrichment.links(game).first())
            assertEquals("Private", movies.entries.first().single().watches.single().note)
        }
    }

    @Test
    fun changingTvmazeDiscardsOnlyItsOwnCoverAndRejectsStaleDownloads() = withDatabase { path ->
        path.useLibrary {
            val ref = MediaRef(MediaKind.SERIES, series.addSeries(SeriesDraft("Local show", 17, true)))
            val cover = remote.copy(source = ArtworkSource.TVMAZE, url = maze.imageUrl)
            enrichment.link(ref, wiki)
            enrichment.link(ref, maze)
            enrichment.setArtwork(ref, cover)
            enrichment.link(ref, maze.copy(description = "Updated"))
            assertContentEquals(cover.bytes, enrichment.artwork(ref).first()?.bytes)
            enrichment.link(ref, maze.copy(imageUrl = "https://example.org/new.jpg"))
            assertNull(enrichment.artwork(ref).first())
            assertFailsWith<IllegalArgumentException> { enrichment.setArtwork(ref, cover) }
            enrichment.link(ref, maze)
            enrichment.setArtwork(ref, cover)
            enrichment.unlink(ref, ProviderId.TVMAZE)
            assertNull(enrichment.artwork(ref).first())
            assertEquals(listOf(wiki), enrichment.links(ref).first())
            enrichment.setArtwork(ref, file)
            enrichment.link(ref, maze)
            enrichment.unlink(ref, ProviderId.TVMAZE)
            assertContentEquals(file.bytes, enrichment.artwork(ref).first()?.bytes)
        }
    }

    @Test
    fun clearCacheRetainsRemoteReferencesAndImportedChunksAcrossReopen() = withDatabase { path ->
        val (song, movie) = path.useLibrary {
            val song = MediaRef(MediaKind.MUSIC, music.addSong(SongDraft("Song", "Artist")))
            val movie = MediaRef(MediaKind.MOVIE, movies.addMovie("Movie", null, null, null))
            enrichment.setArtwork(song, file)
            enrichment.setArtwork(movie, remote)
            enrichment.clearCache()
            song to movie
        }
        path.useLibrary {
            assertEquals(remote.copy(bytes = null), enrichment.artwork(movie).first())
            assertContentEquals(file.bytes, enrichment.artwork(song).first()?.bytes)
            enrichment.removeArtwork(song)
            assertNull(enrichment.artwork(song).first())
        }
    }

    @Test
    fun exceeding32MiBEvictsLeastRecentlyReadRemoteBytes() = withDatabase { path ->
        path.useLibrary {
            val refs = List(7) { MediaRef(MediaKind.MOVIE, movies.addMovie("Movie $it", null, null, null)) }
            val large = remote.copy(bytes = ByteArray(MAX_ARTWORK_BYTES) { it.toByte() })
            refs.take(6).forEach { enrichment.setArtwork(it, large) }
            assertContentEquals(large.bytes, enrichment.artwork(refs[0]).first()?.bytes)
            enrichment.setArtwork(refs.last(), large)
            assertEquals(remote.copy(bytes = null), enrichment.artwork(refs[1]).first())
            assertContentEquals(large.bytes, enrichment.artwork(refs[0]).first()?.bytes)
            assertContentEquals(large.bytes, enrichment.artwork(refs.last()).first()?.bytes)
        }
    }

    @Test
    fun failedChunkWriteRollsBackCoverReplacement() = withDatabase { path ->
        val ref = path.useLibrary {
            val ref = MediaRef(MediaKind.MOVIE, movies.addMovie("Movie", null, null, null))
            enrichment.setArtwork(ref, file)
            ref
        }
        DriverManager.getConnection("jdbc:sqlite:$path").use { db ->
            db.createStatement().use {
                it.execute("CREATE TRIGGER fail_write BEFORE INSERT ON artwork_chunk BEGIN SELECT RAISE(ABORT, 'test'); END")
            }
        }
        path.useLibrary {
            assertFailsWith<java.sql.SQLException> { enrichment.setArtwork(ref, remote) }
            assertContentEquals(file.bytes, enrichment.artwork(ref).first()?.bytes)
        }
    }
}
