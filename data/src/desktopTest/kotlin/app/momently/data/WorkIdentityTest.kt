package app.momently.data

import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

class WorkIdentityTest {
    private val day = LocalDate(2026, 1, 2)
    private val film = MetadataCandidate(
        ProviderId.TMDB, "42", "Private payload", "Private synopsis", "en-US",
        "https://www.themoviedb.org/movie/42", screen = ScreenInfo(original = "Original", complete = true),
    )
    private val show = film.copy(sourceUrl = "https://www.themoviedb.org/tv/42")
    private val wiki = MetadataCandidate(
        ProviderId.WIKIDATA, "Q42", "From the web", "", "en", "https://www.wikidata.org/wiki/Q42",
    )
    private val trackId = "22222222-1111-4444-bbbb-555555555555"
    private val recording = MetadataCandidate(
        ProviderId.MUSICBRAINZ, trackId, "Recording", "", "und", "https://musicbrainz.org/recording/$trackId",
    )

    private fun devices(test: suspend (MediaLibrary, MediaLibrary, MediaLibrary) -> Unit) = runBlocking {
        val root = Files.createTempDirectory("work-identity")
        val dbs = (1..3).map { openMediaLibrary(root.resolve("$it.db")) }
        try {
            test(dbs[0], dbs[1], dbs[2])
        } finally {
            dbs.forEach { it.close() }
            root.toFile().deleteRecursively()
        }
    }

    private suspend fun MediaLibrary.populate(): Set<MediaRef> {
        val filmId = movies.addMovie("Film", 2021, null, WatchDraft(day), film)
        val game = games.saveGame(null, GameDraft("Game", "PC"), GamePage.Igdb.resolve("game-42"))
        games.logSession(game, day, 37)
        val showId = series.addSeries(SeriesDraft("Series"), show)
        series.recordEpisode(showId, 1, 1, WatchDraft(day))
        val song = music.addSong(SongDraft("Song", "Artist", "Album", track = 3), recording)
        music.logListen(song, day, "")
        return setOf(MediaRef(MediaKind.MOVIE, filmId), MediaRef(MediaKind.GAME, game),
            MediaRef(MediaKind.SERIES, showId), MediaRef(MediaKind.MUSIC, song))
    }

    private suspend fun MediaLibrary.plan(json: String) =
        assertNotNull(backup.review(json).merge)(MatchPolicy())

    @Test
    fun independentLibrariesSharePublicKeysWithoutSharingCachedDataOrCollapsingEvents() = devices { a, b, c ->
        val left = a.populate()
        val right = b.populate()
        assertTrue(left.intersect(right).isEmpty())
        val file = b.backup.exportJson()
        assertFalse("Private payload" in file || "Private synopsis" in file || "https://" in file)
        val append = a.backup.review(file)
        assertEquals(4, append.skipped)
        assertTrue(append.entries.all { it.conflict == ImportConflict.ENTRY })
        val plan = a.plan(file)
        assertTrue(plan.pairs.isEmpty())
        val review = plan.review(emptyMap())
        assertTrue(review.conflicts.isEmpty(), review.conflicts.toString())
        val result = review.confirm(emptyMap())
        assertEquals(listOf(1, 1, 1, 1), listOf(result.movies, result.games, result.series, result.songs))
        assertEquals(8, result.events)
        assertEquals(74L, a.games.games.first().single().totalMinutes)
        assertEquals(left, a.enrichment.workIdentities().keys)
        val both = a.backup.exportJson()
        c.backup.restore(both)
        assertEquals(a.enrichment.workIdentities(), c.enrichment.workIdentities())
        assertFailsWith<AlreadyLinked> { c.movies.addMovie("Different title", null, null, null, film) }
        assertEquals(4, c.backup.review(file).skipped)
        assertEquals(8, c.plan(file).review(emptyMap()).confirm(emptyMap()).events)
        val reverse = b.plan(both).review(emptyMap())
        assertEquals(8, reverse.confirm(emptyMap()).events)
        assertEquals(right, b.enrichment.workIdentities().keys)
        for (ref in right) b.enrichment.unlink(ref, b.enrichment.identities(ref).first().keys.single())
        val noIds = b.backup.exportJson()
        assertTrue(a.plan(noIds).pairs.isEmpty())
        assertEquals(4, a.backup.review(noIds).skipped)
    }

    @Test
    fun contradictoryStrongKeysAndForgedIdentitiesDoNotChangeTheLibrary() = devices { a, b, c ->
        val left = MediaRef(MediaKind.MOVIE, a.movies.addMovie("Film", 2021, null, null, film))
        val right = MediaRef(MediaKind.MOVIE, b.movies.addMovie("Film", 2021, null, null, film))
        a.enrichment.link(left, wiki)
        b.enrichment.link(right, wiki.copy(externalId = "Q43", sourceUrl = "https://www.wikidata.org/wiki/Q43"))
        val before = a.backup.exportJson()
        val file = b.backup.exportJson()
        assertFailsWith<WorkIdentityConflict> { a.plan(file) }
        assertFailsWith<IllegalArgumentException> { c.backup.restore(file.replace("Q43", "https://example.org")) }
        assertFailsWith<IllegalArgumentException> { c.backup.restore(file.replace("TMDB", "TVMAZE")) }
        assertEquals(before, a.backup.exportJson())
        assertTrue(c.movies.entries.first().isEmpty())
    }

    @Test
    fun unlinkedSteamPageStillHasAProductButAccountIsNotAnIdentity() = devices { a, b, _ ->
        val item = StoreGame(GameStore.STEAM, "local-account", "620", "Portal 2")
        val id = a.games.confirmStoreGames(a.games.previewStoreGames(listOf(item))).single()
        val ref = MediaRef(MediaKind.GAME, id)
        a.enrichment.unlink(ref, ProviderId.STEAM)
        assertTrue(a.enrichment.identities(ref).first().isEmpty())
        assertEquals("620", a.enrichment.matchIdentities().getValue(ref)[ProviderId.STEAM])
        val page = assertNotNull(GamePage.Steam.resolve("620"))
        assertFailsWith<AlreadyLinked> { a.games.saveGame(null, GameDraft("Other"), page) }
        b.games.saveGame(null, GameDraft("Portal 2"), page)
        val file = b.backup.exportJson()
        assertEquals(1, a.backup.review(file).skipped)
        assertEquals(1, b.backup.review(a.backup.exportJson()).skipped)
        assertEquals(1, a.plan(file).review(emptyMap()).confirm(emptyMap()).games)
    }

    @Test
    fun samePageOnBaseAndDlcRequiresDistinctRoles() = devices { a, b, _ ->
        val app = assertNotNull(GamePage.Steam.resolve("620"))
        val base = a.games.saveGame(null, GameDraft("Base", "PC"), app)
        val dlc = a.games.saveGame(null, GameDraft("Expansion", "PC"))
        val relation = GameRelation(dlc, base, GameRelationType.DLC_OF)
        a.games.addRelation(relation)
        a.enrichment.link(MediaRef(MediaKind.GAME, dlc), app)
        assertFailsWith<AlreadyLinked> { a.games.removeRelation(relation) }
        assertEquals(relation, a.games.relations.first().single())
        assertEquals(2, b.backup.restore(a.backup.exportJson()).games)
    }

    @Test
    fun matchingAnEntryDoesNotTransferPrivateClientProgress() = devices { a, b, c ->
        val source = assertNotNull(GamePage.Igdb.resolve("beta"))
        val local = a.games.saveGame(null, GameDraft("Beta"), source)
        val remote = b.games.saveGame(null, GameDraft("Beta"), source)
        val award = PlatformAward("10", "Hidden", true, 1700000000L, hidden = true)
        val input = PlatformSnapshot(PlatformSource.PSN, "Playnite", "one", "PS5:A", "Beta", listOf(award))
        val progress = assertNotNull(b.enrichment.clientProgress)
        progress.confirm(progress.review(listOf(input)), mapOf(input.identity to remote))
        b.games.logSession(remote, day, 42)
        val file = b.backup.exportJson()
        assertEquals(1, a.plan(file).review(emptyMap()).confirm(emptyMap()).games)
        assertTrue(assertNotNull(a.enrichment.clientProgress).observe(local).first().isEmpty())
        assertEquals(42L, a.games.games.first().single().totalMinutes)
        c.backup.restore(file)
        assertEquals(input, assertNotNull(c.enrichment.clientProgress).observe(remote).first().single())
    }

    @Test
    fun sameGameIdDoesNotCollapseEditionsOrPlatforms() = devices { a, b, _ ->
        val app = assertNotNull(GamePage.Steam.resolve("42"))
        a.games.saveGame(null, GameDraft("Game", "PC"), app)
        b.games.saveGame(null, GameDraft("Game", "PC", "Deluxe"), app)
        b.games.saveGame(null, GameDraft("Game", "Deck"), app)
        val file = b.backup.exportJson()
        assertEquals(0, a.backup.review(file).skipped)
        val plan = a.plan(file)
        assertTrue(plan.pairs.isEmpty())
        assertEquals(3, plan.review(emptyMap()).confirm(emptyMap()).games)
    }
}
