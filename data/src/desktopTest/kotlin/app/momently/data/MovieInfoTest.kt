package app.momently.data

import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

class MovieInfoTest {
    private val details = MovieInfo(
        originalTitle = "Winter Crossing", premiereDate = LocalDate(2024, 2, 29),
        genres = "Drama, Adventure", synopsis = "A crossing in winter.", directors = "Lea",
        cast = "Alex, Kai", review = "The opening scene stayed with me.",
    )

    @Test
    fun premiereAndReviewRemainSeparateFromViewingsAcrossEditsAndRestarts() = runBlocking {
        val folder = Files.createTempDirectory("momently-movie-info")
        val path = folder.resolve("movies.db")
        try {
            val library = openMediaLibrary(path)
            val movies = library.movies
            try {
                val id = movies.addMovie("冬渡", null, 17, WatchDraft(null, "Festival"), details = details)
                val saved = movies.entries.first().single()
                assertEquals(2024, saved.year)
                assertEquals(details, saved.details)
                assertFailsWith<IllegalArgumentException> { movies.editMovie(id, "Wrong year", 2023) }
                assertFailsWith<IllegalArgumentException> { movies.editMovie(id, "Mismatch", 2025, details) }
                assertEquals(saved, movies.entries.first().single())
                movies.editMovie(id, "Crossing", null)
                assertEquals(details, movies.entries.first().single().details)
                movies.addWatch(id, WatchDraft(LocalDate(2025, 1, 5), "Second visit"))
                movies.editMovie(id, "Crossing", 2024, details.copy(review = "A quiet ending"))
                movies.editWatch(saved.watches.single().id, WatchDraft(null, "Festival screening"))
            } finally {
                library.close()
            }
            val reopened = openMediaLibrary(path)
            try {
                val film = reopened.movies.entries.first().single()
                assertEquals("Crossing", film.title)
                assertEquals(details.copy(review = "A quiet ending"), film.details)
                assertEquals(listOf("Second visit", "Festival screening"), film.watches.map { it.note })
                assertEquals(17, film.rating)
                reopened.movies.editMovie(film.id, film.title, null, MovieInfo())
                val cleared = reopened.movies.entries.first().single()
                assertEquals(MovieInfo(), cleared.details)
                assertNull(cleared.year)
                assertEquals(film.watches, cleared.watches)
            } finally {
                reopened.close()
            }
        } finally {
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun invalidSourceRollsBackDetailsAndServerImportsNeedNoExtraRow() = runBlocking {
        val folder = Files.createTempDirectory("momently-movie-source")
        val library = openMediaLibrary(folder.resolve("movies.db"))
        try {
            val invalid = MetadataCandidate(ProviderId.WIKIDATA, "bad", "Film", "", "en", "")
            assertFailsWith<IllegalArgumentException> {
                library.movies.addMovie("Film", 2024, null, WatchDraft(null), invalid, details)
            }
            assertTrue(library.movies.entries.first().isEmpty())
            val profile = ServerProfile("home", ServerKind.JELLYFIN, "Home", "https://media.invalid", "host", "user", "reader")
            val item = RemoteItem("movie", MediaKind.MOVIE, "A film")
            library.servers.save(profile)
            library.servers.apply(profile.id, "films", listOf(ImportChoice(item, null)))
            val imported = library.movies.entries.first().single()
            assertEquals(MovieInfo(), imported.details)
            library.movies.editMovie(imported.id, imported.title, null, details)
            assertEquals(details, library.movies.entries.first().single().details)
            assertEquals(imported.id, library.servers.bindings(profile.id).single().ref.id)
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }
}
