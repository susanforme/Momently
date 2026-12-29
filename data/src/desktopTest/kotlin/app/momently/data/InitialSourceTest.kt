package app.momently.data

import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class InitialSourceTest {
    @Test
    fun providerChoicesCommitWithTheEntryAndRejectMismatchedIdentities() = runBlocking {
        val folder = Files.createTempDirectory("initial-source")
        val library = openMediaLibrary(folder.resolve("source.db"))
        try {
            with(library) {
                val show = MetadataCandidate(
                    ProviderId.TVMAZE, "42", "External", "Series", "en", "https://www.tvmaze.com/shows/42",
                )
                val game = assertNotNull(GamePage.Steam.resolve("74"))
                val id = "22222222-1111-4444-bbbb-555555555555"
                val song = MetadataCandidate(
                    ProviderId.MUSICBRAINZ, id, "Track", "Extra", "und", "https://musicbrainz.org/recording/$id",
                )
                val empty = backup.exportJson(includeArtwork = true)
                assertFailsWith<IllegalArgumentException> { music.addSong(SongDraft("X", "A", "B"), show) }
                assertFailsWith<IllegalArgumentException> { series.addSeries(SeriesDraft("Y"), game) }
                assertFailsWith<IllegalArgumentException> { games.saveGame(null, GameDraft("Z"), song) }
                assertFailsWith<IllegalArgumentException> { movies.addMovie("A", null, null, null, show) }
                assertEquals(empty, backup.exportJson(includeArtwork = true))
                val seriesId = series.addSeries(SeriesDraft("Private title"), show)
                val gameId = games.saveGame(null, GameDraft("Local", "Desktop", "Deluxe"), game)
                val songId = music.addSong(SongDraft("Live", "A", "B"), song)
                assertEquals(show, enrichment.links(MediaRef(MediaKind.SERIES, seriesId)).first().single())
                assertEquals(game, enrichment.links(MediaRef(MediaKind.GAME, gameId)).first().single())
                assertEquals(song, enrichment.links(MediaRef(MediaKind.MUSIC, songId)).first().single())
                assertEquals("Private title", series.entries.first().single().details.title)
                assertEquals("Deluxe", games.games.first().single().details.edition)
                assertEquals(3, backup.preview(backup.exportJson(includeArtwork = true)).sources)
                assertFailsWith<IllegalArgumentException> { games.saveGame(gameId, GameDraft("Changed"), game) }
                assertEquals("Local", games.games.first().single().details.title)
            }
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }
}
