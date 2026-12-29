package app.momently.data

import app.momently.data.providers.MetadataHttp
import app.momently.data.providers.tvMazeEpisodes
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate

class TvMazeEpisodesTest {
    @Test
    fun normalizesRegularEpisodesAndSkipsAmbiguousNumbersAndInvalidDates() = runTest {
        var requests = 0
        val http = MetadataHttp { url, params ->
            requests++
            assertEquals("https://api.tvmaze.com/shows/42/episodes", url)
            assertTrue(params.isEmpty())
            """[
                {"id":2,"type":"regular","season":1,"number":2,"name":" Two ","airdate":null},
                {"id":1,"type":"regular","season":1,"number":1,"name":"One","airdate":"2024-02-29"},
                {"id":3,"type":"regular","season":1,"number":3,"name":"A"},
                {"id":4,"type":"regular","season":1,"number":3,"name":"B"},
                {"id":5,"type":"regular","season":1,"number":4,"name":"C"},
                {"id":5,"type":"regular","season":2,"number":4,"name":"D"},
                {"id":7,"type":"significant_special","season":1,"number":5,"name":"Extra"},
                {"id":8,"type":"regular","season":1,"number":null,"name":"Untitled"},
                {"id":9,"type":"regular","season":1,"number":6,"name":"Unknown","airdate":"2023-02-29"}
            ]"""
        }
        for (id in listOf("", "0", "042", "-7", "42?specials=1", "42/episodes")) {
            assertFailsWith<IllegalArgumentException> { tvMazeEpisodes(http, id) }
        }
        assertEquals(0, requests)
        val result = tvMazeEpisodes(http, "42")
        assertEquals(1, requests)
        assertEquals(7, result.skipped)
        assertEquals(listOf(
            CatalogEpisode("1", 1, 1, "One", LocalDate(2024, 2, 29)),
            CatalogEpisode("2", 1, 2, "Two", null),
        ), result.episodes)
        assertFailsWith<ProviderBusyException> {
            tvMazeEpisodes(MetadataHttp { _, _ -> throw ProviderBusyException() }, "42")
        }
    }

    @Test
    fun rechecksLinkAndEveryMissingNumberAtomicallyAndPreservesCreditsAfterUnlink() = runTest {
        val folder = Files.createTempDirectory("momently-episode-import")
        val library = openMediaLibrary(folder.resolve("shows.db"))
        try {
            val series = library.series
            val id = series.addSeries(SeriesDraft("East"))
            val ref = MediaRef(MediaKind.SERIES, id)
            suspend fun link(show: String) {
                library.enrichment.link(ref, MetadataCandidate(ProviderId.TVMAZE, show, "East", "", "und",
                    "https://www.tvmaze.com/shows/$show"))
            }
            val day = LocalDate(2021, 2, 4)
            val one = CatalogEpisode("12", 1, 1, "Remote", day)
            val two = CatalogEpisode("13", 1, 2, "Second", null)
            val catalog = EpisodeCatalog(ProviderId.TVMAZE, "42", listOf(one, two), 0)
            series.saveSeasonDetails(id, 1, 8)
            series.saveEpisodeDetails(id, 1, 2, "Keep local", day)
            series.recordEpisode(id, 1, 2, WatchDraft(null, "History"))
            series.saveProgress(id, 1, 2, 22)
            val before = series.entries.first().single()
            link("43")
            assertFailsWith<IllegalStateException> { series.appendEpisodes(id, catalog, setOf("12")) }
            link("42")
            assertFailsWith<IllegalStateException> { series.appendEpisodes(id, catalog, setOf("12", "13")) }
            assertEquals(before, series.entries.first().single())
            assertEquals(1, series.appendEpisodes(id, catalog, setOf("12")))
            val renamed = catalog.copy(episodes = listOf(one.copy(number = 3)))
            assertFailsWith<IllegalStateException> { series.appendEpisodes(id, renamed, setOf("12")) }
            library.enrichment.unlink(ref, ProviderId.TVMAZE)
            val show = series.entries.first().single()
            val (added, local) = show.seasons.single().episodes
            assertEquals(before.seasons.single().episodes.single(), local)
            assertEquals(8L, show.expectedCount)
            assertEquals(1, show.watchedCount)
            assertEquals(day, added.airedOn)
            assertEquals("Remote", added.title)
            assertFalse(added.watched)
            assertEquals(EpisodeOrigin(ProviderId.TVMAZE, "42", "12"), added.origin)
            series.saveEpisodeDetails(id, 1, 1, "My title", null)
            assertEquals(added.origin, series.entries.first().single().seasons.single().episodes.first().origin)
            link("42")
            library.management.trash(setOf(ref))
            assertFailsWith<IllegalStateException> {
                series.appendEpisodes(id, catalog.copy(episodes = listOf(two.copy(number = 4))), setOf("13"))
            }
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }
}
