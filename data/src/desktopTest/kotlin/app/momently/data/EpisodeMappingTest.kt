package app.momently.data

import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

class EpisodeMappingTest {
    private val date = LocalDate(2025, 1, 1)
    private val candidate = EpisodeCandidate(
        EpisodeMappingKey("TVMAZE", "501", EpisodeOrder.BROADCAST, "321"), 1, 1,
        EpisodeFacts("Crossing", "Original", "Synopsis", "Crew", date, "p1"), EpisodeFacts(title = "Season", imageRef = "s1"),
    )

    @Test
    fun identityOutranksHintsAndConflictingMetadataRequiresReview() {
        val first = SeriesEpisode("a", 1, 0, emptyList(), title = "Other")
        val second = SeriesEpisode("b", 2, 0, emptyList(), title = "Crossing", airedOn = date)
        fun series(a: SeriesEpisode, b: SeriesEpisode) = SeriesEntry("show", SeriesDraft("Title"),
            listOf(SeriesSeason("s", 1, listOf(a, b))))
        val ambiguous = series(first, second).compareEpisode(candidate, emptyList())
        assertTrue(ambiguous.ambiguous)
        assertTrue(ambiguous.suggested.isEmpty())
        val original = second.copy(origin = EpisodeOrigin(ProviderId.TVMAZE, "501", "321"))
        assertEquals(setOf("b"), series(first, original).compareEpisode(candidate, emptyList()).suggested)
        val manual = EpisodeMapping(candidate, setOf("a"))
        assertEquals(setOf("a"), series(first, original).compareEpisode(candidate, listOf(manual)).suggested)
        assertFailsWith<IllegalArgumentException> { EpisodeFacts(imageRef = "https://private/path") }
    }

    @Test
    fun mappedIdentityProtectsAgainstStaleBatchAppendEvenAfterRenumbering() = runBlocking {
        val folder = Files.createTempDirectory("episode-guard")
        val library = openMediaLibrary(folder.resolve("db.sqlite"))
        try {
            val series = library.series
            val store = checkNotNull(series.mappings)
            val id = series.addSeries(SeriesDraft("Title"))
            library.enrichment.link(MediaRef(MediaKind.SERIES, id), MetadataCandidate(ProviderId.TVMAZE, "501",
                "Title", "", "und", "https://www.tvmaze.com/shows/501"))
            series.saveProgress(id, 1, 1, 20)
            val before = series.entries.first().single()
            store.apply(id, candidate, setOf(before.seasons.single().episodes.single().id), null)
            val renamed = CatalogEpisode("321", 1, 2, "Renamed", date)
            val catalog = EpisodeCatalog(ProviderId.TVMAZE, "501", listOf(renamed), 0)
            assertFailsWith<IllegalStateException> { series.appendEpisodes(id, catalog, setOf("321")) }
            assertEquals(before, series.entries.first().single())
            store.apply(id, candidate, emptySet(), store.observe(id).first().single())
            assertEquals(1, series.appendEpisodes(id, catalog, setOf("321")))
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun splitCombineRebindAndUnlinkNeverMoveWatchesOrRewriteLocalFacts() = runBlocking {
        val folder = Files.createTempDirectory("episode-alias")
        val db = folder.resolve("db.sqlite")
        val library = openMediaLibrary(db)
        try {
            val series = library.series
            val maps = checkNotNull(series.mappings)
            val id = series.addSeries(SeriesDraft("Title"))
            series.recordEpisode(id, 0, 1, WatchDraft(date, "Special"))
            series.recordEpisode(id, 1, 1, WatchDraft(date, "Original"))
            series.saveEpisodeDetails(id, 1, 1, "Local edit", date)
            val before = series.entries.first().single()
            val ids = before.seasons.map { it.episodes.single().id }.toSet()
            val special = ids.first()
            maps.apply(id, candidate, ids, null)
            val dvd = candidate.copy(key = candidate.key.copy(order = EpisodeOrder.DVD))
            maps.apply(id, dvd, setOf(special), null)
            val saved = maps.observe(id).first()
            assertEquals(2, saved.size)
            val previous = saved.single { it.candidate == candidate }
            assertEquals(ids, previous.localEpisodeIds)
            val other = series.addSeries(SeriesDraft("Another"))
            series.recordEpisode(other, 1, 1, WatchDraft(date))
            val foreign = series.entries.first().single { it.id == other }.seasons.single().episodes.single().id
            assertFailsWith<IllegalStateException> { maps.apply(id, candidate, ids + foreign, previous) }
            val updated = candidate.copy(number = 5)
            maps.apply(id, updated, setOf(special), previous)
            assertFailsWith<IllegalStateException> { maps.apply(id, candidate, emptySet(), previous) }
            assertEquals(before, series.entries.first().single { it.id == id })
            val current = maps.observe(id).first().single { it.candidate == updated }
            maps.apply(id, updated, emptySet(), current)
            assertEquals(before, series.entries.first().single { it.id == id })
            library.close()
            val reopened = openMediaLibrary(db)
            try {
                val last = checkNotNull(reopened.series.mappings).observe(id).first().single()
                assertEquals(dvd, last.candidate)
                assertEquals(setOf(special), last.localEpisodeIds)
                assertEquals(before, reopened.series.entries.first().single { it.id == id })
            } finally { reopened.close() }
        } finally {
            runCatching { library.close() }
            folder.toFile().deleteRecursively()
        }
    }
}
