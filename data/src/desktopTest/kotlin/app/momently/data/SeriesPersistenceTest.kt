package app.momently.data

import app.momently.media.EpisodeMark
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
    fun seasonMarksPreserveProgressAndHistoryAndRejectStaleBatches() = runTest {
        val folder = Files.createTempDirectory("series-mark")
        val path = folder.resolve("library.db")
        try {
            val library = openMediaLibrary(path)
            try {
                val shows = library.series
                val id = shows.addSeries(SeriesDraft("Summer"))
                shows.recordEpisode(id, 1, 1, WatchDraft(null, "Original"))
                shows.saveProgress(id, 1, 1, 7)
                shows.saveProgress(id, 1, 2, 14)
                shows.saveProgress(id, 0, 1, 9)
                val before = shows.entries.first().single()
                val (logged, paused) = before.seasons.last().episodes
                val episode = EpisodeMark(2, paused.id)
                val new = EpisodeMark(3, null)
                assertFailsWith<IllegalStateException> {
                    shows.setEpisodeMarks(id, 1, listOf(new, episode, EpisodeMark(1, logged.id)), true)
                }
                assertEquals(before, shows.entries.first().single())
                assertFailsWith<IllegalStateException> {
                    shows.setEpisodeMarks(id, 1, listOf(new, EpisodeMark(2, null)), true)
                }
                assertEquals(before, shows.entries.first().single())
                assertFailsWith<IllegalArgumentException> { shows.setEpisodeMarks(id, 1, listOf(episode, episode), true) }
                assertFailsWith<IllegalArgumentException> { shows.setEpisodeMarks(id, 1, listOf(new), false) }
                shows.setEpisodeMarks(id, 1, listOf(episode, new), true)
                val marked = shows.entries.first().single()
                assertEquals(3, marked.watchedCount)
                assertEquals(before.seasons.first(), marked.seasons.first())
                assertEquals(logged, marked.seasons.last().episodes.first())
                assertEquals(paused.copy(seenWithoutHistory = true), marked.seasons.last().episodes[1])
                assertFailsWith<IllegalStateException> {
                    shows.setEpisodeMarks(id, 1, listOf(episode, EpisodeMark(1, logged.id)), false)
                }
                assertEquals(marked, shows.entries.first().single())
                shows.setEpisodeMarks(id, 1, listOf(episode), false)
            } finally {
                library.close()
            }
            val reopened = openMediaLibrary(path)
            try {
                val show = reopened.series.entries.first().single()
                assertEquals(2, show.watchedCount)
                val (first, second, third) = show.seasons.last().episodes
                assertEquals("Original", first.watches.single().note)
                assertEquals(7, first.progressMinutes)
                assertEquals(14, second.progressMinutes)
                assertEquals(false, second.watched)
                assertEquals(true, third.seenWithoutHistory)
                assertEquals(emptyList(), third.watches)
            } finally {
                reopened.close()
            }
        } finally {
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun correctingOneViewingPreservesItsIdentityAndResumePosition() = runTest {
        val folder = Files.createTempDirectory("series-correction")
        val path = folder.resolve("library.db")
        try {
            val library = openMediaLibrary(path)
            val before = try {
                val shows = library.series
                val id = shows.addSeries(SeriesDraft("Replays"))
                shows.recordEpisode(id, 2, 5, WatchDraft(null, "Unknown day"))
                shows.recordEpisode(id, 2, 5, WatchDraft(LocalDate(2023, 3, 4), "Second"))
                shows.saveProgress(id, 2, 5, 13)
                val original = shows.entries.first().single().seasons.single()
                val target = original.episodes.single().watches.last()
                shows.editEpisodeWatch(target.id, WatchDraft(LocalDate(2023, 3, 2), "First"))
                assertFailsWith<IllegalStateException> { shows.editEpisodeWatch("missing", WatchDraft(null)) }
                original
            } finally {
                library.close()
            }
            val reopened = openMediaLibrary(path)
            try {
                val show = reopened.series.entries.first().single()
                val episode = before.episodes.single()
                val corrected = episode.watches.last().copy(date = LocalDate(2023, 3, 2), note = "First")
                val expected = episode.copy(watches = listOf(episode.watches.first(), corrected))
                assertEquals(listOf(before.copy(episodes = listOf(expected))), show.seasons)
                assertEquals(1, show.watchedCount)
                assertEquals(13, show.seasons.single().episodes.single().progressMinutes)
            } finally {
                reopened.close()
            }
        } finally {
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun seasonIdentitySurvivesRewatchAndReopen() = runTest {
        val folder = Files.createTempDirectory("series")
        val path = folder.resolve("library.db")
        val updated = SeriesDraft("Revised", 16, true, "Family")
        try {
            val library = openMediaLibrary(path)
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
            val reopened = openMediaLibrary(path)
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
