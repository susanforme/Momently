package app.momently.data

import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

class LibraryMatchStoreTest {
    private val movie = MetadataCandidate(ProviderId.TMDB, "157336", "Interstellar", "", "en-US",
        "https://www.themoviedb.org/movie/157336", screen = ScreenInfo(complete = true))
    private val tv = MetadataCandidate(ProviderId.TVMAZE, "17861", "Dark", "", "und",
        "https://www.tvmaze.com/shows/17861", "https://static.tvmaze.com/uploads/images/medium_portrait/1/2.jpg")
    private val steam = checkNotNull(GamePage.Steam.resolve("620"))
    private val custom = Artwork(ArtworkSource.FILE, null, 5, 8, byteArrayOf(1, 2, 3))

    private fun withLibrary(block: suspend MediaLibrary.() -> Unit) = runBlocking {
        val root = Files.createTempDirectory("library-match")
        val library = openMediaLibrary(root.resolve("test.db"))
        try {
            library.block()
        } finally {
            library.close()
            root.toFile().deleteRecursively()
        }
    }

    @Test fun onlyActiveUnlinkedTitlesEnterTheScanAndManualChoicesSurvive() = withLibrary {
        val film = MediaRef(MediaKind.MOVIE, movies.addMovie("星际穿越", 2014, 19, WatchDraft(null, "Private")))
        val show = MediaRef(MediaKind.SERIES, series.addSeries(SeriesDraft("暗黑", 17, true, "Private")))
        val game = MediaRef(MediaKind.GAME, games.saveGame(null,
            GameDraft("传送门 2", "PC", "Standard", priorMinutes = 25, releaseDate = LocalDate(2011, 4, 19))))
        music.addSong(SongDraft("A song", "Artist"))
        games.saveGame(null, GameDraft("Existing"), checkNotNull(GamePage.Steam.resolve("400")))
        management.trash(setOf(MediaRef(MediaKind.MOVIE, movies.addMovie("Trash", null, null, null))))
        enrichment.setArtwork(film, custom)
        enrichment.setArtwork(show, custom)
        enrichment.removeArtwork(show)
        val targets = enrichment.matchTargets().associateBy { it.ref }
        assertEquals(setOf(film, show, game), targets.keys)
        assertEquals(MatchTarget(film, "星际穿越", 2014), targets[film])
        assertEquals(MatchTarget(show, "暗黑"), targets[show])
        assertEquals(MatchTarget(game, "传送门 2", 2011, "PC", "Standard"), targets[game])
        val before = Triple(movies.entries.first(), series.entries.first(), games.games.first())
        enrichment.linkMatch(targets.getValue(film), movie)
        enrichment.linkMatch(targets.getValue(show), tv)
        enrichment.linkMatch(targets.getValue(game), steam.copy(title = "Portal 2"))
        assertTrue(enrichment.matchTargets().isEmpty())
        assertEquals(before, Triple(movies.entries.first(), series.entries.first(), games.games.first()))
        assertEquals(movie, enrichment.links(film).first().single())
        assertEquals(tv, enrichment.links(show).first().single())
        assertEquals(steam, enrichment.links(game).first().single())
        assertContentEquals(custom.bytes, enrichment.artwork(film).first()?.bytes)
        val batch = checkNotNull(enrichment.coverBatch)
        assertNull(batch.requests(film).first())
        assertNull(batch.requests(show).first())
        assertEquals(GameStore.STEAM, batch.scan().single { it.ref == game }.store)
    }

    @Test fun staleYearEditionTrashAndInterveningAssociationAbortWithoutOverwriting() = withLibrary {
        val film = movies.addMovie("Same", 2005, null, null)
        val game = games.saveGame(null, GameDraft("Game", "PC"))
        val show = MediaRef(MediaKind.SERIES, series.addSeries(SeriesDraft("Show")))
        val targets = enrichment.matchTargets().associateBy { it.ref.kind }
        movies.editMovie(film, "Same", 2014)
        games.saveGame(game, GameDraft("Game", "PC", "Remake"))
        management.trash(setOf(show))
        assertFailsWith<IllegalStateException> { enrichment.linkMatch(targets.getValue(MediaKind.MOVIE), movie) }
        assertFailsWith<IllegalStateException> { enrichment.linkMatch(targets.getValue(MediaKind.GAME), steam) }
        assertFailsWith<IllegalStateException> { enrichment.linkMatch(targets.getValue(MediaKind.SERIES), tv) }
        management.restore(setOf(show))
        val manual = MetadataCandidate(ProviderId.WIKIDATA, "Q42", "Custom", "", "en", "https://www.wikidata.org/wiki/Q42")
        enrichment.link(show, manual)
        assertFailsWith<IllegalStateException> { enrichment.linkMatch(targets.getValue(MediaKind.SERIES), tv) }
        assertEquals(listOf(manual), enrichment.links(show).first())
        assertEquals(3, enrichment.matchTargets().size)
    }

    @Test fun wikiOnlyTargetsPreserveTranslationsAndRequireTheSameIdentityAtCommit() = withLibrary {
        val wiki = MetadataCandidate(ProviderId.WIKIDATA, "Q42", "Title", "", "en", "https://www.wikidata.org/wiki/Q42")
        val zh = wiki.copy(language = "zh", title = "本地化片名")
        val ref = MediaRef(MediaKind.MOVIE, movies.addMovie("Local", null, null, null, wiki))
        enrichment.link(ref, zh)
        games.saveGame(null, GameDraft("Already linked"), assertNotNull(GamePage.Igdb.resolve("portal-2")))
        val target = enrichment.matchTargets().single()
        assertEquals(MatchTarget(ref, "Local", wikiId = "Q42"), target)
        val other = wiki.copy(externalId = "Q43", sourceUrl = "https://www.wikidata.org/wiki/Q43")
        assertFailsWith<IllegalStateException> { enrichment.linkMatch(target, other) }
        enrichment.link(ref, other)
        assertFailsWith<IllegalStateException> { enrichment.linkMatch(target, movie) }
        enrichment.link(ref, wiki)
        enrichment.link(ref, zh)
        enrichment.linkMatch(target, movie)
        assertEquals(setOf(wiki, zh, movie), enrichment.links(ref).first().toSet())
        assertTrue(enrichment.matchTargets().isEmpty())
    }

    @Test fun refuseIncompleteWrongKindOrClaimedSourcesIncludingTrashedOwners() = withLibrary {
        movies.addMovie("Local", null, null, null)
        val target = enrichment.matchTargets().single()
        assertFailsWith<IllegalArgumentException> { enrichment.linkMatch(target, movie.copy(screen = ScreenInfo())) }
        assertFailsWith<IllegalArgumentException> { enrichment.linkMatch(target, tv) }
        val owner = MediaRef(MediaKind.MOVIE, movies.addMovie("Already linked", null, null, null, movie))
        management.trash(setOf(owner))
        assertFailsWith<AlreadyLinked> { enrichment.linkMatch(target, movie) }
        assertEquals(target, enrichment.matchTargets().single())
    }

    @Test fun steamSearchMustRespectTheImportedAppIdAndCanonicalStoreUrl() = withLibrary {
        val item = StoreGame(GameStore.STEAM, "local", "620", "Portal 2")
        val id = games.confirmStoreGames(games.previewStoreGames(listOf(item))).single()
        enrichment.unlink(MediaRef(MediaKind.GAME, id), ProviderId.STEAM)
        val target = enrichment.matchTargets().single()
        assertFailsWith<IllegalStateException> {
            enrichment.linkMatch(target, checkNotNull(GamePage.Steam.resolve("400")))
        }
        assertFailsWith<IllegalArgumentException> {
            enrichment.linkMatch(target, steam.copy(sourceUrl = "https://example.org"))
        }
        enrichment.linkMatch(target, steam)
        assertEquals(steam, enrichment.links(target.ref).first().single())
    }
}
