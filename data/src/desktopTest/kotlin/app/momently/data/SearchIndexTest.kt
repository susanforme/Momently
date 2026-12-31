package app.momently.data

import app.momently.media.*
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import kotlin.test.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class SearchIndexTest {
    private fun withLibrary(block: suspend MediaLibrary.(Path) -> Unit) = runBlocking {
        val dir = Files.createTempDirectory("momently-search-index")
        val path = dir.resolve("library.db")
        val library = openMediaLibrary(path)
        try { library.block(path) } finally {
            library.close()
            dir.toFile().deleteRecursively()
        }
    }

    private suspend fun MediaLibrary.ids(word: String, filter: SearchFilter = SearchFilter()) =
        search(word, filter).first().map { it.id }.toSet()

    @Test
    fun cursorSurvivesRemovalAndSearchObservesAnotherHandle() = withLibrary { path ->
        val first = movies.addMovie("A 海", null, null, null)
        val next = movies.addMovie("B 海", null, null, null)
        val cursor = searchPage("海", SearchFilter(), 1).first().hits.single()
        assertEquals(first, cursor.id)
        val other = openMediaLibrary(path)
        try {
            other.management.trash(setOf(MediaRef(MediaKind.MOVIE, first)))
            other.games.saveGame(null, GameDraft("0 海"))
            assertEquals(listOf(next), searchAfter("海", SearchFilter(), 1, cursor).first().hits.map { it.id })
            val changes = withTimeout(5000) {
                search("远山").onEach { if (it.isEmpty()) other.movies.editMovie(next, "远山", null) }
                    .take(2).toList()
            }
            assertTrue(changes.first().isEmpty())
            assertEquals(next, changes.last().single().id)
            rebuildSearchIndex()
            assertEquals(setOf(next), ids(next))
        } finally { other.close() }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun rapidTypingRechecksTrigramsAndReturnsTheLatestLiteral() = withLibrary {
        movies.addMovie("abc bcd cde", null, null, null)
        val target = games.saveGame(null, GameDraft("🪐ABCDE 海"))
        val latest = withTimeout(5000) {
            flowOf("a", "ab", "abc", "abcd", "abcde").flatMapLatest { term ->
                searchPage(term, SearchFilter(), 10).map { term to it }
            }.first { it.first == "abcde" }
        }
        assertEquals(target, latest.second.hits.single().id)
        assertEquals(setOf(target), ids("abcde"))
        assertEquals(setOf(target), ids("🪐"))
        assertTrue(ids("海\nabc").isEmpty())
    }

    @Test
    fun searchDistinguishesArtistsEditionsAndTracks() = withLibrary {
        val artist = music.saveArtist(null, ArtistDraft("Echo", aliases = listOf("冬季"), source = "Q18"))
        val other = music.saveArtist(null, ArtistDraft("Echo"))
        val album = music.saveAlbum(null, AlbumDraft("Rain", artist, "Deluxe", rating = 15, favorite = true, review = "推荐"))
        music.saveAlbum(null, AlbumDraft("Rain", other, "Studio"))
        assertEquals(setOf("artist:$artist", "album:$album"), ids("冬季"))
        assertEquals(setOf("artist:$artist"), ids("Q18"))
        assertEquals(setOf("artist:$artist"), ids(artist))
        assertEquals(setOf("album:$album"), ids(album))
        assertEquals(setOf("album:$album"), ids("推荐", SearchFilter(favoritesOnly = true)))
        val hit = search("Deluxe").first().single()
        assertEquals(15, hit.rating)
        assertEquals("Echo · Deluxe", hit.subtitle)
        assertEquals(setOf("album:$album"), ids("Deluxe", SearchFilter(loggableOnly = true)))
        music.setAlbumTrashed(album, true)
        assertTrue(ids("Deluxe").isEmpty())
        music.setAlbumTrashed(album, false)
        assertEquals(setOf("album:$album"), ids("Deluxe"))
        val song = music.saveRecording(null, SongDraft("Wind", "Echo", "Rain"), RecordingSelection(artist, album))
        assertEquals(setOf(song, "album:$album"), ids("冬季", SearchFilter(loggableOnly = true)))
        music.saveArtist(artist, ArtistDraft("Echo", aliases = listOf("晴天")))
        assertTrue(ids("冬季").isEmpty())
        assertEquals(setOf("artist:$artist", "album:$album", song), ids("晴天"))
    }

    @Test
    fun albumCoverFollowsActivePrimaryTracksWithoutBorrowingAcrossEditions() = withLibrary {
        val artist = music.saveArtist(null, ArtistDraft("Echo"))
        val album = music.saveAlbum(null, AlbumDraft("Rain", artist, "Studio"))
        val deluxe = music.saveAlbum(null, AlbumDraft("Rain", artist, "Deluxe"))
        val selection = RecordingSelection(artist, album)
        fun owner(id: String) = MediaRef(MediaKind.MUSIC, id)
        val first = owner(music.saveRecording(null, SongDraft("A", "Echo", "Rain", track = 1), selection))
        val second = owner(music.saveRecording(null, SongDraft("B", "Echo", "Rain", track = 2), selection))
        music.attachRelease(first.id, "Echo", "Rain", 1, 1, RecordingSelection(artist, deluxe))
        val image = inspectArtwork(ByteArrayOutputStream().apply {
            ImageIO.write(BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB), "png", this)
        }.toByteArray())
        enrichment.setArtwork(first, image, ArtworkRole.BACKDROP)
        enrichment.setArtwork(second, image)
        val changes = withTimeout(5000) {
            search("Rain").map { hits ->
                assertNull(hits.single { it.id == "album:$deluxe" }.artworkRef)
                hits.single { it.id == "album:$album" }.artworkRef
            }.distinctUntilChanged().onEach { if (it == second) enrichment.setArtwork(first, image) }.take(2).toList()
        }
        assertEquals(listOf(second, first), changes)
        management.trash(setOf(first))
        assertEquals(second, search(album).first().single().artworkRef)
        enrichment.removeArtwork(second)
        val empty = search(album).first().single()
        assertEquals("album:$album", empty.id)
        assertNull(empty.artworkRef)
    }

    @Test
    fun filmAndEpisodeFieldsExcludePrivateBindingsAndSerializedPayloads() = withLibrary {
        val movie = movies.addMovie("Local", null, null, null)
        movies.saveEdition(movie, null, EditionDraft("导演剪辑版", fileRef = "private-file.mkv"))
        assertEquals(setOf(movie), ids("剪辑"))
        assertTrue(ids("private-file").isEmpty())
        val show = series.addSeries(SeriesDraft("Show"))
        series.saveEpisodeDetails(show, 0, 1, "花絮", null)
        val local = series.entries.first().single().seasons.single().episodes.single().id
        val mapping = EpisodeCandidate(EpisodeMappingKey("TMDB", "PrivateScope", EpisodeOrder.DVD, "ep570"),
            1, 1, EpisodeFacts("幕后", "Outtakes", imageRef = "PrivateImage"))
        checkNotNull(series.mappings).apply(show, mapping, setOf(local), null)
        for (term in listOf("S00E01", "花絮", "幕后", "Outtakes", "ep570")) assertEquals(setOf(show), ids(term), term)
        for (term in listOf("PrivateScope", "PrivateImage", "imageRef")) assertTrue(ids(term).isEmpty(), term)
    }

    @Test
    fun sourceRefreshReplacesVisibleFieldsAndKeepsUrlsAndJsonKeysHidden() = withLibrary { path ->
        val film = MetadataCandidate(
            ProviderId.TMDB, "42", "Selected title", "Remote synopsis", "en-US",
            "https://www.themoviedb.org/movie/42", "https://image.tmdb.org/t/p/w342/hiddenposter.jpg",
            ScreenInfo(original = "Other", creators = "Director", scoreTenths = 83, complete = true),
        )
        val id = movies.addMovie("Local", null, null, null, film)
        val ref = MediaRef(MediaKind.MOVIE, id)
        for (term in listOf("Other", "Director", "Remote", "42")) assertEquals(setOf(id), ids(term), term)
        for (term in listOf("hiddenposter", "scoreTenths", "themoviedb.org")) assertTrue(ids(term).isEmpty(), term)
        enrichment.link(ref, film.copy(description = "Updated"))
        assertEquals(film.screen, enrichment.workMetadata()[ref]?.single()?.screen)
        assertTrue(ids("Remote").isEmpty())
        assertEquals(setOf(id), ids("updated"))
        // Simulate a restore which bypasses the driver's write notifications.
        DriverManager.getConnection("jdbc:sqlite:$path").use { connection ->
            connection.createStatement().use { it.executeUpdate("UPDATE metadata_link SET screen_expires = 1") }
        }
        assertFalse(ref in enrichment.workMetadata())
        assertEquals("42", enrichment.matchIdentities()[ref]?.get(ProviderId.TMDB))
        rebuildSearchIndex()
        assertTrue(ids("Updated").isEmpty())
        enrichment.link(ref, film.copy(description = "Fresh"))
        assertEquals(setOf(id), ids("Fresh"))
        enrichment.unlink(ref, ProviderId.TMDB)
        assertTrue(ids("Fresh").isEmpty())
        assertTrue(ids("Updated").isEmpty())
        assertEquals(setOf(id), ids("Local"))
    }
}
