package app.momently

import app.momently.data.*
import app.momently.media.*
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class LibraryMatcherTest {
    private class Catalog : MetadataService {
        var tmdb = true
        var failImage = false
        var busy = false
        val searches = mutableListOf<String>()
        val downloads = mutableListOf<ArtworkSource>()
        var results: (ProviderId, String) -> List<MetadataCandidate> = { _, _ -> emptyList() }
        var steam: (String) -> List<MetadataCandidate> = { emptyList() }
        var evidence = emptyMap<String, WikiMatchEvidence>()
        override suspend fun hasTmdbToken() = tmdb
        override suspend fun searchSteamGames(query: String, language: String): List<MetadataCandidate> {
            searches.add(query)
            return steam(query)
        }
        override suspend fun search(provider: ProviderId, kind: MediaKind, query: String, language: String): List<MetadataCandidate> {
            searches.add(query)
            if (busy) throw ProviderBusyException()
            return results(provider, query)
        }
        override suspend fun wikiMatchEvidence(kind: MediaKind, ids: List<String>) = evidence.filterKeys { it in ids }
        override suspend fun tmdbDetails(kind: MediaKind, selected: MetadataCandidate) =
            selected.copy(screen = (selected.screen ?: ScreenInfo()).copy(complete = true),
                imageUrl = "https://image.tmdb.org/t/p/w342/film.jpg")
        override suspend fun tvMazeDetails(id: String) =
            MetadataCandidate(ProviderId.TVMAZE, id, "Dark", "", "und", "https://www.tvmaze.com/shows/$id",
                "https://static.tvmaze.com/uploads/images/medium_portrait/504/1262352.jpg")
        override suspend fun download(source: ArtworkSource, url: String): Artwork {
            downloads.add(source)
            check(!failImage)
            val bytes = ByteArrayOutputStream().apply {
                ImageIO.write(BufferedImage(40, 60, BufferedImage.TYPE_INT_RGB), "png", this)
            }.toByteArray()
            return inspectArtwork(bytes, source, url).copy(expiresAtMillis = System.currentTimeMillis() + 120_000)
        }
    }

    private fun fixture(block: suspend MediaLibrary.(Catalog, LibraryMatcher, DataPreferences) -> Unit) = runBlocking {
        val folder = Files.createTempDirectory("library-matcher")
        val library = openMediaLibrary(folder.resolve("library.db"))
        val settings = DataPreferences(object : AppearanceStore {
            override fun read(key: String): String? = null
            override fun write(key: String, value: String) = Unit
        })
        val catalog = Catalog()
        try {
            library.block(catalog, LibraryMatcher(EntrySources(library.enrichment, catalog, NoDocuments), settings, "zh"), settings)
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }

    private fun film(id: String, year: Int, title: String = "Dune") =
        MetadataCandidate(ProviderId.TMDB, id, title, "", "en-US", "https://www.themoviedb.org/movie/$id",
            screen = ScreenInfo(date = "$year-01-01"))

    private fun wiki(id: String, title: String) = MetadataCandidate(ProviderId.WIKIDATA, id,
        title, "", "zh-hans", "https://www.wikidata.org/wiki/$id")

    @Test fun fillsThreeKindsAndUsesVerifiedCrossIdsWithoutRequiringVisibleCards() = fixture { api, state, _ ->
        val movie = MediaRef(MediaKind.MOVIE, movies.addMovie("Dune", 2021, 17, WatchDraft(null, "Private")))
        val show = MediaRef(MediaKind.SERIES, series.addSeries(SeriesDraft("暗黑")))
        val game = MediaRef(MediaKind.GAME, games.saveGame(null, GameDraft("星露谷物语")))
        val existing = MediaRef(MediaKind.GAME, games.saveGame(null, GameDraft("独立标题"), wiki("Q9", "Portal")))
        api.results = { provider, title ->
            when (provider) {
                ProviderId.TMDB -> if (title == "Dune") listOf(film("1", 1984), film("2", 2021)) else emptyList()
                ProviderId.WIKIDATA -> listOf(wiki(if (title == "暗黑") "Q1" else "Q2", title), wiki("Q3", title))
                else -> emptyList()
            }
        }
        api.evidence = mapOf("Q1" to WikiMatchEvidence(tvMazeIds = listOf("17861")),
            "Q2" to WikiMatchEvidence(steamIds = listOf("413150")), "Q9" to WikiMatchEvidence(steamIds = listOf("400")))
        state.run()
        assertEquals(4, state.processed)
        assertEquals(4, state.linked)
        assertEquals(4, state.covers)
        assertTrue(state.rows.isEmpty())
        assertEquals("2", enrichment.links(movie).first().single().externalId)
        assertEquals("17861", enrichment.links(show).first().single().externalId)
        assertEquals("413150", enrichment.links(game).first().single().externalId)
        assertEquals(setOf("400", "Q9"), enrichment.links(existing).first().map { it.externalId }.toSet())
        for (ref in listOf(movie, show, game, existing)) assertNotNull(enrichment.artwork(ref).first()?.bytes)
        assertTrue(api.searches.all { it in listOf("Dune", "暗黑", "星露谷物语") })
    }

    @Test fun noSilentMatchForTiesFuzzyHitsOrConflictingYears() = fixture { api, state, prefs ->
        prefs.select(MediaKind.MOVIE, listOf(ProviderId.TMDB))
        val refs = listOf("Dune", "Dune 2", "Old").map {
            MediaRef(MediaKind.MOVIE, movies.addMovie(it, if (it == "Old") 2001 else null, null, null))
        }
        api.results = { _, title -> if (title == "Old") listOf(film("3", 2012, "Old"))
            else listOf(film("1", 1984), film("2", 2021), film("1", 1984)) }
        state.run()
        assertEquals(3, state.rows.count { it.issue == MatchIssue.Choice })
        assertEquals(2, state.rows.first { it.target.ref == refs.first() }.candidates.size)
        for (ref in refs) assertTrue(enrichment.links(ref).first().isEmpty())
        assertTrue(api.downloads.isEmpty())
    }

    @Test fun rateLimitPausesThenRetriesOnlyFailuresAndKeepsCommittedLinks() = fixture { api, state, prefs ->
        prefs.select(MediaKind.GAME, emptyList())
        prefs.select(MediaKind.MOVIE, listOf(ProviderId.TMDB))
        games.saveGame(null, GameDraft("Private offline"))
        movies.addMovie("Dune", null, null, null)
        movies.addMovie("Other", null, null, null)
        api.busy = true
        api.results = { _, title -> listOf(film(if (title == "Dune") "1" else "2", 2000, title)) }
        state.run()
        assertTrue(state.paused && state.rateLimited)
        assertEquals(listOf("Dune"), api.searches)
        api.busy = false
        api.failImage = true
        state.run()
        assertEquals(1, state.noSource)
        assertEquals(1, state.linked)
        assertEquals(setOf(MatchIssue.Failed, MatchIssue.CoverFailed), state.rows.map { it.issue }.toSet())
        api.failImage = false
        state.run(retry = true)
        assertEquals(listOf("Dune", "Other", "Dune"), api.searches)
        assertEquals(2, state.covers)
        assertEquals(2, state.linked)
        assertTrue(state.rows.isEmpty())
    }

    @Test fun steamExactTitleRespectsCoverAndLocalOnlyPreferences() = fixture { api, state, prefs ->
        prefs.select(MediaKind.MOVIE, emptyList())
        prefs.chooseAutoCovers(false)
        movies.addMovie("Local", null, null, null)
        val game = MediaRef(MediaKind.GAME, games.saveGame(null, GameDraft("Portal")))
        api.steam = { listOf(checkNotNull(GamePage.Steam.resolve("620")).copy(title = "Portal 2"),
            checkNotNull(GamePage.Steam.resolve("400")).copy(title = "PORTAL™")) }
        state.run()
        assertEquals(1, state.noSource)
        assertEquals(listOf("Portal"), api.searches)
        assertEquals("400", enrichment.links(game).first().single().externalId)
        assertTrue(api.downloads.isEmpty())
    }
}
