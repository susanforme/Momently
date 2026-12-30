package app.momently

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class MovieVersionBoardTest {
    @Test fun fillsOnlyCheckedBlankFieldsWithoutTouchingLocalTitleReviewOrHistory() {
        val dir = Files.createTempDirectory("film-board")
        val db = openMediaLibrary(dir.resolve("library.db"))
        try {
            val library = db.movies
            val movie = runBlocking {
                val candidate = MetadataCandidate(ProviderId.TMDB, "42", "A new title", "Saved synopsis", "en-US",
                    "https://www.themoviedb.org/movie/42", screen = ScreenInfo("Original", "2018-02-25",
                        genres = "Mystery", cast = "Cast", creators = "Director", complete = true))
                val id = library.addMovie("Local title", 2019, 16, null, candidate,
                    MovieInfo(genres = "Handwritten", review = "My notes"))
                val cut = library.saveEdition(id, null, EditionDraft("Long cut", 135, "cut.mkv"))
                library.addEditionWatch(id, cut, WatchDraft(null, "Screening"))
                library.entries.first().single()
            }
            runDesktopComposeUiTest(1120, 850) {
                setContent {
                    WithMetadata(db.enrichment, NoDocuments) {
                        val movies by library.entries.collectAsState(listOf(movie))
                        MovieVersionBoard(movies.single(), library, {}) {}
                    }
                }
                fun node(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                node("versionField-title").assertIsNotEnabled()
                node("versionField-date").assertIsNotEnabled()
                node("versionField-genres").assertIsNotEnabled()
                node("versionField-cast").performScrollTo().assertIsOn().performClick()
                node("versionApply").performScrollTo().performClick()
                node("versionUpdated")
            }
            val after = runBlocking { library.entries.first().single() }
            assertEquals(movie.copy(details = movie.details.copy(originalTitle = "Original",
                synopsis = "Saved synopsis", directors = "Director")), after)
        } finally {
            db.close()
            dir.toFile().deleteRecursively()
        }
    }
}
