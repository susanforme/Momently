package app.momently

import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

class ActivityEditionsTest {
    @Test
    fun twoCutsOfOneFilmAppearAsSeparateEventsForTheSameWork() = runBlocking {
        val folder = Files.createTempDirectory("movie-activity")
        val db = openMediaLibrary(folder.resolve("library.db"))
        try {
            val film = db.movies.addMovie("Crossing", null, null, null)
            val day = LocalDate(2024, 12, 30)
            val labels = setOf("Theatrical", "Extended")
            for (label in labels) {
                val cut = db.movies.saveEdition(film, null, EditionDraft(label))
                db.movies.addEditionWatch(film, cut, WatchDraft(day))
            }
            val events = db.eventDays().first().single().groups
            val summary = activitySummary(events, ActivityPeriod(2025, week = day.isoWeek()))
            assertEquals(1, summary.totals.films)
            assertEquals(2, summary.totals.screenings)
            assertEquals(MediaRef(MediaKind.MOVIE, film), summary.works.single().first)
            assertEquals(labels, summary.days.single().value.map { it.hit.subtitle }.toSet())
        } finally {
            db.close()
            folder.toFile().deleteRecursively()
        }
    }
}
