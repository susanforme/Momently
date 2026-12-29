package app.momently.data

import app.momently.media.SeriesDraft
import app.momently.media.WatchDraft
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate

class SeriesPersistenceTest {
    @Test
    fun seasonIdentitySurvivesRewatchAndReopen() = runTest {
        val folder = Files.createTempDirectory("series")
        val path = folder.resolve("library.db")
        val updated = SeriesDraft("Revised", 16, true, "Family")
        try {
            val library = openMovieLibrary(path)
            try {
                val shows = library.series
                val id = shows.addSeries(SeriesDraft("My Series"))
                shows.saveProgress(id, 1, 1, 24)
                shows.recordEpisode(id, 1, 1, WatchDraft(null))
                shows.recordEpisode(id, 1, 1, WatchDraft(LocalDate(2020, 2, 29), "Again"))
                shows.recordEpisode(id, 0, 1, WatchDraft(null))
                shows.saveProgress(id, 2, 1, 8)
                assertFailsWith<IllegalArgumentException> { shows.saveProgress(id, 3, 0, 20) }
                shows.editSeries(id, updated)
            } finally {
                library.close()
            }
            val reopened = openMovieLibrary(path)
            try {
                val show = reopened.series.entries.first().single()
                assertEquals(updated, show.details)
                assertEquals(1, show.watchedCount)
                assertEquals(listOf(0, 1, 2), show.seasons.map { it.number })
                val episode = show.seasons[1].episodes.single()
                assertEquals(0, episode.progressMinutes)
                assertEquals(2, episode.watches.size)
                assertEquals(LocalDate(2020, 2, 29), episode.watches.first().date)
                assertEquals("Again", episode.watches.first().note)
                assertEquals(8, show.seasons[2].episodes.single().progressMinutes)
            } finally {
                reopened.close()
            }
        } finally {
            folder.toFile().deleteRecursively()
        }
    }
}
