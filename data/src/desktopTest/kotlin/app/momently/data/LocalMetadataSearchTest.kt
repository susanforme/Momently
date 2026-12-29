package app.momently.data

import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate

class LocalMetadataSearchTest {
    private fun withLibrary(block: suspend MediaLibrary.() -> Unit) = runBlocking {
        val folder = Files.createTempDirectory("momently-search-fields")
        val library = openMediaLibrary(folder.resolve("library.db"))
        try {
            library.block()
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }

    private suspend fun MediaLibrary.only(term: String, id: String) {
        val page = searchPage(term, SearchFilter(), 1).first()
        assertFalse(page.hasMore)
        assertEquals(id, page.hits.single().id)
    }

    @Test
    fun localMovieCreditsPremieresAndSavedDescriptionsRespectLanguageEditsAndUnlink() = withLibrary {
        val info = MovieInfo(originalTitle = "Safe Passage", premiereDate = LocalDate(1997, 11, 13),
            directors = "山田・太郎", cast = "让·雷诺, Eva Stone", genres = "悬疑", synopsis = "归航")
        val id = movies.addMovie("故乡", null, 15, WatchDraft(null, "Hidden viewing note"), details = info)
        val ref = MediaRef(MediaKind.MOVIE, id)
        val en = MetadataCandidate(ProviderId.WIKIDATA, "Q42", "Return", "Across the Pacific", "en",
            "https://www.wikidata.org/wiki/Q42")
        enrichment.link(ref, en)
        enrichment.link(ref, en.copy(title = "归途", description = "Pacific 远航 · 100%_!", language = "zh"))
        for (term in listOf("让·雷诺", "让雷诺", "山田・太郎", "山田太郎", "eVA sTone", "1997-11-13",
            "归航", "safe passage", "悬疑", "归途", "Return", "PACIFIC", "远航", "100%_!")) only(term, id)
        for (privateTerm in listOf("www.wikidata.org", "Hidden viewing note", "100AB!")) {
            assertTrue(search(privateTerm).first().isEmpty())
        }
        movies.editMovie(id, "故乡", 1997, info.copy(cast = "", directors = ""))
        assertTrue(search("让雷诺").first().isEmpty())
        assertTrue(search("山田太郎").first().isEmpty())
        enrichment.unlink(ref, ProviderId.WIKIDATA)
        assertTrue(search("pacific").first().isEmpty())
        only("故乡", id)
        val game = games.saveGame(null, GameDraft("Night", releaseDate = LocalDate(2021, 3, 4)))
        only("2021-03-04", game)
    }

    @Test
    fun episodeMatchesReturnOneLocalSeriesEvenAcrossMultipleSeasonsAndFollowLocalEdits() = withLibrary {
        val id = series.addSeries(SeriesDraft("East", favorite = true))
        val ref = MediaRef(MediaKind.SERIES, id)
        val provider = ProviderId.TVMAZE
        enrichment.link(ref, MetadataCandidate(provider, "41", "East", "", "und", "https://www.tvmaze.com/shows/41"))
        series.saveEpisodeDetails(id, 0, 1, "序章 · 荒原", null)
        val rows = listOf(
            CatalogEpisode("950001", 1, 1, "荒原 100%_!", LocalDate(2020, 1, 2)),
            CatalogEpisode("950002", 1, 2, "荒原 Chapter II", LocalDate(2020, 1, 9)),
            CatalogEpisode("950003", 2, 1, "荒原 结局", null),
        )
        series.appendEpisodes(id, EpisodeCatalog(provider, "41", rows, 0), rows.map { it.externalId }.toSet())
        series.recordEpisode(id, 1, 1, WatchDraft(LocalDate(2021, 2, 1), "Hidden episode note"))
        for (term in listOf("荒原", "序章", "100%_!", "chapter ii", "结局", "2020-01-02", "950001")) only(term, id)
        assertTrue(search("Hidden episode note").first().isEmpty())
        val criteria = SearchFilter(setOf(MediaKind.SERIES), favoritesOnly = true, activityFrom = LocalDate(2021, 2, 1))
        assertEquals(id, search("荒原", criteria).first().single().id)
        assertTrue(search("荒原", criteria.copy(kinds = setOf(MediaKind.MOVIE))).first().isEmpty())
        val changes = withTimeout(10_000) {
            search("100%_!").onEach { hits ->
                if (hits.isNotEmpty()) series.saveEpisodeDetails(id, 1, 1, "", null)
            }.take(2).toList()
        }
        assertTrue(changes.last().isEmpty())
        assertTrue(search("2020-01-02").first().isEmpty())
        // Clearing local details leaves the episode and its source credit intact.
        only("950001", id)
        management.trash(setOf(ref))
        for (term in listOf("950001", "荒原", "序章")) assertTrue(search(term).first().isEmpty())
        management.restore(setOf(ref))
        only("荒原", id)
    }

    @Test
    fun multipleCreditsAndCompilationHitsNeverDuplicateASong() = withLibrary {
        val song = music.addSong(SongDraft("Night", "North", "Live", collaborators = listOf("Rivers", "River")),
            source = null)
        music.addRelease(song, "River", "Riverbank")
        music.addRelease(song, "Others", "River live")
        only("River", song)
        management.trash(setOf(MediaRef(MediaKind.MUSIC, song)))
        assertTrue(search("River").first().isEmpty())
    }
}
