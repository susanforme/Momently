package app.momently.data.vault

import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

class JournalMergeTest {
    private val date = LocalDate(2024, 1, 2)

    private fun devices(test: suspend (MediaLibrary, MediaLibrary, VaultSettings) -> Unit) = runBlocking {
        val root = Files.createTempDirectory("momently-merge")
        val first = openMediaLibrary(root.resolve("a.db"))
        val second = openMediaLibrary(root.resolve("b.db"))
        try {
            test(first, second, VaultSettings(location = root.resolve("journal").toString(), encrypted = false))
        } finally {
            first.close()
            second.close()
            root.toFile().deleteRecursively()
        }
    }

    private suspend fun MediaLibrary.review(settings: VaultSettings) = checkNotNull(backup.vault).sync(settings)

    private suspend fun MediaLibrary.sync(settings: VaultSettings) {
        val preview = review(settings)
        assertTrue(preview.conflicts.isEmpty(), preview.conflicts.map { it.field }.toString())
        preview.confirm(emptySet())
    }

    @Test
    fun concurrentEpisodeCreationPreservesIndependentMarkResumeHistoryAndMetadata() = devices { a, b, settings ->
        val show = a.series.addSeries(SeriesDraft("First light"))
        a.sync(settings)
        b.sync(settings)
        a.series.setEpisodeMarks(show, 1, listOf(EpisodeMark(1, null)), true)
        a.series.saveEpisodeDetails(show, 1, 1, "Pilot", null)
        a.series.recordEpisode(show, 1, 2, WatchDraft(date, "First"))
        b.series.saveProgress(show, 1, 1, 17)
        b.series.saveEpisodeDetails(show, 1, 1, "", date)
        b.series.recordEpisode(show, 1, 2, WatchDraft(null, "Other"))
        val previous = b.series.entries.first().single().seasons.single().episodes.map { it.id }
        a.sync(settings)
        val review = b.review(settings)
        assertTrue(review.conflicts.isEmpty())
        assertTrue(review.changes.any { it.field == "seenWithoutHistory" && it.incoming })
        assertTrue(review.changes.any { it.field == "progressMinutes" && !it.incoming })
        assertFalse(b.series.entries.first().single().seasons.single().episodes.first().watched)
        review.confirm(emptySet())
        a.sync(settings)
        assertEquals(previous, b.series.entries.first().single().seasons.single().episodes.map { it.id })
        for (library in listOf(a, b)) {
            val episodes = library.series.entries.first().single().seasons.single().episodes
            val first = episodes.first()
            assertTrue(first.watched && first.watches.isEmpty())
            assertEquals(17, first.progressMinutes)
            assertEquals("Pilot", first.title)
            assertEquals(date, first.airedOn)
            assertEquals(setOf("First", "Other"), episodes.last().watches.map { it.note }.toSet())
            assertTrue(library.review(settings).changes.isEmpty())
        }
    }

    @Test
    fun addingThenClearingOptionalFieldsDoesNotOverwriteOtherDeviceEdits() = devices { a, b, settings ->
        val movie = a.movies.addMovie("Film", null, null, null)
        a.sync(settings)
        b.sync(settings)
        a.movies.editMovie(movie, "Film", null, MovieInfo(review = "My review"))
        b.movies.editMovie(movie, "Film", null, MovieInfo(synopsis = "Plot"))
        a.sync(settings)
        b.sync(settings)
        a.sync(settings)
        val combined = MovieInfo(review = "My review", synopsis = "Plot")
        assertEquals(combined, a.movies.entries.first().single().details)
        a.movies.editMovie(movie, "Film", null, MovieInfo())
        b.movies.editMovie(movie, "Film", null, combined.copy(cast = "New cast"))
        a.sync(settings)
        b.sync(settings)
        a.sync(settings)
        for (library in listOf(a, b)) {
            assertEquals(MovieInfo(cast = "New cast"), library.movies.entries.first().single().details)
        }
    }

    @Test
    fun incompatibleArtistAndAlbumEditsOfferOneChoiceAndKeepIndependentChanges() {
        for (useRemote in listOf(true, false)) devices { a, b, settings ->
            val song = a.music.addSong(SongDraft("Song", "One"))
            val refs = setOf(MediaRef(MediaKind.MUSIC, song))
            a.sync(settings)
            b.sync(settings)
            a.music.editSong(song, SongDraft("Song", "Two", "Live", 4, rating = 17, disc = 2))
            a.music.logListen(song, date, "A")
            a.management.addTag(refs, "Classical")
            b.music.editSong(song, SongDraft("Song", "One", genre = "Baroque", collaborators = listOf("Two")))
            b.music.addRelease(song, "Two", "Live", 1, 1)
            b.music.addRelease(song, "Various", "Compilation")
            b.music.logListen(song, date, "B")
            b.management.addTag(refs, "Study")
            a.sync(settings)
            val preview = b.review(settings)
            val choice = preview.conflicts.single()
            assertEquals("tracks", choice.field)
            assertTrue(choice.local.orEmpty().contains("One") && choice.remote.orEmpty().contains("Two"))
            assertEquals("One", b.music.songs.first().single().details.artist)
            preview.confirm(if (useRemote) setOf(choice.key) else emptySet())
            a.sync(settings)
            for (library in listOf(a, b)) {
                val saved = library.music.songs.first().single()
                assertEquals(if (useRemote) "Two" else "One", saved.details.artist)
                assertEquals(if (useRemote) "Live" else "", saved.details.album)
                assertEquals(if (useRemote) 2 else null, saved.details.disc)
                assertEquals(if (useRemote) emptyList() else listOf("Two"), saved.details.collaborators)
                assertEquals(if (useRemote) setOf("Compilation") else setOf("Live", "Compilation"),
                    saved.releases.map { it.album }.toSet())
                assertEquals(17, saved.details.rating)
                assertEquals("Baroque", saved.details.genre)
                assertEquals(setOf("A", "B"), saved.listens.map { it.note }.toSet())
                assertEquals(setOf("Classical", "Study"), library.management.entries.first().single().tags)
                val repeat = library.review(settings)
                assertTrue(repeat.changes.isEmpty() && repeat.conflicts.isEmpty())
            }
        }
    }

    @Test
    fun conflictingDatesCanBeResolvedWithoutDroppingReviewsAndGameRating() = devices { a, b, settings ->
        val movie = a.movies.addMovie("Film", 2000, null, null)
        val game = a.games.saveGame(null, GameDraft("Game"))
        a.sync(settings)
        b.sync(settings)
        val premiere = LocalDate(2000, 5, 1)
        a.movies.editMovie(movie, "Film", 2000, MovieInfo(premiereDate = premiere, review = "Excellent"))
        b.movies.editMovie(movie, "Film", 2002)
        a.games.saveGame(game, GameDraft("Game", completedOn = LocalDate(2024, 1, 1), rating = 16))
        b.games.saveGame(game, GameDraft("Game", startedOn = date))
        a.sync(settings)
        val preview = b.review(settings)
        assertEquals(setOf("premiereDate", "startedOn"), preview.conflicts.map { it.field }.toSet())
        preview.confirm(setOf(preview.conflicts.single { it.field == "premiereDate" }.key))
        a.sync(settings)
        for (db in listOf(a, b)) {
            val saved = db.movies.entries.first().single()
            assertEquals(premiere, saved.details.premiereDate)
            assertEquals(2000, saved.year)
            assertEquals("Excellent", saved.details.review)
            val result = db.games.games.first().single().details
            assertEquals(date, result.startedOn)
            assertNull(result.completedOn)
            assertEquals(16, result.rating)
        }
    }

    @Test
    fun compatibleMusicEditsExposeReadableGuestNamesAndReleaseDetails() = devices { a, b, settings ->
        val song = a.music.addSong(SongDraft("Song", "Singer", "Live", 1))
        a.sync(settings)
        b.sync(settings)
        a.music.editSong(song, SongDraft("Song", "Singer", "Live", 2, collaborators = listOf("Guest")))
        a.music.addRelease(song, "Various", "Compilation", 1, 7)
        b.music.editSong(song, SongDraft("Song", "Singer", "Live", 1, disc = 3))
        a.sync(settings)
        val review = b.review(settings)
        assertTrue(review.conflicts.isEmpty())
        assertEquals("Guest", review.changes.single { it.field == "credits" }.remote)
        val release = review.changes.single { it.field == "releases" }.remote.orEmpty()
        assertTrue(release.contains("Compilation") && release.contains("Various") && release.contains("#7"))
        review.confirm(emptySet())
        a.sync(settings)
        for (db in listOf(a, b)) {
            val saved = db.music.songs.first().single().details
            assertEquals(3, saved.disc)
            assertEquals(2, saved.track)
            assertEquals(listOf("Guest"), saved.collaborators)
        }
    }
}
