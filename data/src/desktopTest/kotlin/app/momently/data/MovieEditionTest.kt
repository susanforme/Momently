package app.momently.data

import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

class MovieEditionTest {
    @Test
    fun statusOnlyCreationAndViewingCorrectionsAreAtomic() = runBlocking {
        val folder = Files.createTempDirectory("film-status")
        val path = folder.resolve("journal.db")
        var library = openMediaLibrary(path)
        try {
            val invalid = MetadataCandidate(ProviderId.WIKIDATA, "bad", "Film", "", "en", "")
            assertFailsWith<IllegalArgumentException> {
                library.movies.addMovie("Invalid", 2022, null, null, source = invalid, seenWithoutHistory = true)
            }
            assertFailsWith<IllegalArgumentException> {
                library.movies.addMovie("Ambiguous", null, null, WatchDraft(null), seenWithoutHistory = true)
            }
            val film = library.movies.addMovie("One", 2022, 0, null, seenWithoutHistory = true)
            library.close()
            library = openMediaLibrary(path)
            val movies = library.movies
            val saved = movies.entries.first().single()
            assertTrue(saved.watched)
            assertTrue(saved.seenWithoutHistory)
            assertTrue(saved.watches.isEmpty())
            assertEquals(0, saved.rating)
            val other = movies.addMovie("Other", null, null, null)
            val cut = movies.saveEdition(film, null, EditionDraft("Theatrical"))
            val unrelated = movies.saveEdition(other, null, EditionDraft("Theatrical"))
            movies.addEditionWatch(film, cut, WatchDraft(null, "Original"))
            suspend fun viewing() = movies.entries.first().single { it.id == film }.watches.single()
            val before = viewing()
            val correction = WatchDraft(LocalDate(2025, 3, 1), "Corrected")
            assertFailsWith<IllegalStateException> { movies.editWatch(before.id, correction, unrelated) }
            assertEquals(before, viewing())
            movies.editWatch(before.id, correction, null)
            assertEquals(Watch(before.id, correction.date, correction.note), viewing())
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun distinctCutsShareTheFilmButNotProgressOrBindings() = runBlocking {
        val folder = Files.createTempDirectory("film-cuts")
        val path = folder.resolve("journal.db")
        var db = openMediaLibrary(path)
        try {
            val film = db.movies.addMovie("One", 2014, 17, null, details = MovieInfo(review = "My review"))
            val other = db.movies.addMovie("Other", null, null, null)
            val first = db.movies.saveEdition(film, null, EditionDraft("Cinema", 100, "local-a.mkv"))
            val second = db.movies.saveEdition(film, null, EditionDraft("Director", 120, "local-b.mkv"))
            assertNotEquals(first, second)
            val day = WatchDraft(LocalDate(2025, 1, 1), "Cinema")
            db.movies.setEditionPosition(film, second, 120000000L)
            db.movies.addEditionWatch(film, first, day)
            assertEquals(120000000L, db.movies.entries.first().single { it.id == film }.editions.single { it.id == second }.positionTicks)
            db.movies.setEditionPosition(film, first, 40000000L)
            db.movies.addEditionWatch(film, second, day.copy(note = "Home"))
            assertFails { db.movies.addEditionWatch(other, first, day) }
            assertFails { db.movies.saveEdition(film, null, EditionDraft("Invalid", binding = EditionBinding("other", "item"))) }
            db.close()
            db = openMediaLibrary(path)
            val films = db.movies.entries.first()
            assertTrue(films.single { it.id == other }.watches.isEmpty())
            val movie = films.single { it.id == film }
            assertEquals("My review", movie.details.review)
            assertEquals(17, movie.rating)
            assertEquals(2, movie.watches.size)
            assertEquals(setOf(first, second), movie.watches.map { it.editionId }.toSet())
            assertEquals(40000000L, movie.editions.single { it.id == first }.positionTicks)
            val cut = movie.editions.single { it.id == second }
            assertEquals(0L, cut.positionTicks)
            db.movies.saveEdition(film, cut, cut.details.copy(name = "Extended"))
            assertFails { db.movies.saveEdition(film, cut, cut.details.copy(name = "Stale")) }
            db.movies.assignEdition(movie.watches.first().id, first)
            assertEquals(setOf(first), db.movies.entries.first().single { it.id == film }.watches.map { it.editionId }.toSet())
        } finally {
            db.close()
            folder.toFile().deleteRecursively()
        }
    }
}
