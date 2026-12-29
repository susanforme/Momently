package app.momently.data

import app.momently.media.SeriesDraft
import app.momently.media.WatchDraft
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate

class EpisodeDetailsTest {
    @Test
    fun estimatesAndAirDatesDoNotCreateHistoryOrReplaceProgress() = runTest {
        val folder = Files.createTempDirectory("momently-episode-info")
        val path = folder.resolve("shows.db")
        val air = LocalDate(2024, 2, 29)
        try {
            val source = openMediaLibrary(path)
            try {
                val shows = source.series
                val id = shows.addSeries(SeriesDraft("Winter"))
                shows.saveSeasonDetails(id, 1, 4)
                shows.saveSeasonDetails(id, 0, 6)
                shows.saveEpisodeDetails(id, 0, 1, "Behind the scenes", null)
                val empty = shows.entries.first().single()
                assertEquals(0, empty.savedCount)
                assertEquals(4L, empty.expectedCount)
                assertEquals(1, empty.seasons.last().nextUnwatched)
                shows.saveEpisodeDetails(id, 1, 3, " Snow ", air)
                shows.recordEpisode(id, 1, 1, WatchDraft(null, "Rewatch later"))
                shows.saveProgress(id, 1, 1, 17)
                val first = shows.entries.first().single().seasons.last().episodes.first()
                shows.saveEpisodeDetails(id, 1, 1, "First snow", air)
                val current = shows.entries.first().single()
                assertEquals(1, current.watchedCount)
                assertEquals(2, current.savedCount)
                assertEquals(2, current.seasons.last().nextUnwatched)
                assertEquals(first.copy(title = "First snow", airedOn = air), current.seasons.last().episodes.first())
                assertFailsWith<IllegalArgumentException> { shows.saveSeasonDetails(id, 1, 1) }
                assertFailsWith<IllegalArgumentException> { shows.saveEpisodeDetails(id, 1, 0, "Bad", air) }
            } finally {
                source.close()
            }
            val restored = openMediaLibrary(path)
            try {
                val shows = restored.series
                val show = shows.entries.first().single()
                val last = show.seasons.last().episodes.last()
                assertEquals(4L, show.expectedCount)
                assertEquals("Snow", last.title)
                assertEquals(air, last.airedOn)
                assertFalse(last.watched)
                shows.saveSeasonDetails(show.id, 1, null)
                shows.saveEpisodeDetails(show.id, 1, 3, "", null)
                val cleared = shows.entries.first().single()
                assertNull(cleared.expectedCount)
                assertEquals(3, cleared.seasons.last().nextUnwatched)
                assertEquals(last.copy(title = "", airedOn = null), cleared.seasons.last().episodes.last())
                shows.saveSeasonDetails(show.id, 1, 2)
                shows.saveProgress(show.id, 1, 4, 6)
                assertNull(shows.entries.first().single().expectedCount)
            } finally {
                restored.close()
            }
        } finally {
            folder.toFile().deleteRecursively()
        }
    }
}
