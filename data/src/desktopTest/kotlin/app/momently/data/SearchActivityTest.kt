package app.momently.data

import app.momently.media.*
import app.momently.media.SearchStatus.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

class SearchActivityTest {
    private val day = LocalDate(2024, 2, 29)
    private val later = LocalDate(2024, 3, 1)

    private fun withLibrary(block: suspend MediaLibrary.() -> Unit) = runBlocking {
        val folder = Files.createTempDirectory("momently-search-activity")
        val library = openMediaLibrary(folder.resolve("library.db"))
        try { library.block() } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }

    private suspend fun MediaLibrary.ids(filter: SearchFilter, query: String = "") =
        search(query, filter).first().map { it.id }.sorted()

    @Test
    fun eachStatusIsScopedAndIndependentOfDateAndResumePosition() = withLibrary {
        val marked = movies.addMovie("Marked", null, null, null)
        movies.setSeenWithoutHistory(marked, true)
        val seen = movies.addMovie("Seen", null, null, WatchDraft(null))
        movies.setPosition(seen, 50L)
        val waiting = movies.addMovie("Later", null, null, null)
        movies.setPosition(waiting, 10L)
        val progress = series.addSeries(SeriesDraft("Started"))
        series.saveProgress(progress, 1, 1, 6)
        val special = series.addSeries(SeriesDraft("Special"))
        series.setEpisodeMarks(special, 0, listOf(EpisodeMark(1, null)), true)
        val empty = series.addSeries(SeriesDraft("Waiting"))
        val song = music.addSong(SongDraft("Song", "Artist"))
        val unheard = music.addSong(SongDraft("Unheard", "Artist"))
        music.logListen(song, day, "")
        suspend fun expect(status: SearchStatus, vararg matches: String) {
            assertEquals(matches.sorted(), ids(SearchFilter(statuses = setOf(status))), status.name)
        }
        expect(MOVIE_WATCHED, marked, seen)
        expect(MOVIE_UNWATCHED, waiting)
        assertEquals(listOf(special, progress).sorted(), ids(SearchFilter(progress = ProgressFilter.ACTIVE)))
        expect(SERIES_STARTED, special, progress)
        expect(SERIES_NOT_STARTED, empty)
        expect(SERIES_PROGRESS, progress)
        expect(MUSIC_LISTENED, song)
        expect(MUSIC_UNPLAYED, unheard)
        for (status in GameStatus.entries) {
            val id = games.saveGame(null, GameDraft(status.name, status = status))
            expect(SearchStatus.valueOf("GAME_" + status.name), id)
        }
        val choices = SearchFilter(statuses = setOf(MOVIE_UNWATCHED, SERIES_STARTED, MUSIC_LISTENED))
        assertEquals(listOf(waiting, special, progress, song).sorted(), ids(choices))
        assertEquals(listOf(special, progress).sorted(), ids(choices.copy(kinds = setOf(MediaKind.SERIES))))
        assertEquals(listOf(song), ids(SearchFilter(activityTo = day)))
    }

    @Test
    fun datesMatchOneVisibleEventAndCombineWithExistingFilters() = withLibrary {
        val movie = movies.addMovie("Water", 2009, 16, WatchDraft(day))
        movies.addWatch(movie, WatchDraft(day))
        movies.addWatch(movie, WatchDraft(later))
        val ref = MediaRef(MediaKind.MOVIE, movie)
        management.addTag(setOf(ref), "Coast")
        management.setFavorite(setOf(ref), true)
        enrichment.saveCustomField(ref, CustomField("Venue", "The Lighthouse"))
        val outside = movies.addMovie("Outside", null, null, WatchDraft(LocalDate(2024, 2, 28)))
        movies.addWatch(outside, WatchDraft(later))
        val game = games.saveGame(null, GameDraft("Game", startedOn = day, priorMinutes = 30))
        games.logSession(game, day, 5)
        val show = series.addSeries(SeriesDraft("Special"))
        series.recordEpisode(show, 0, 1, WatchDraft(day))
        val song = music.addSong(SongDraft("Song", "Artist"))
        music.logListen(song, day, "")
        val sameDay = SearchFilter(activityFrom = day, activityTo = day)
        assertEquals(listOf(movie, game, show, song).sorted(), ids(sameDay))
        assertEquals(listOf(movie, outside).sorted(), ids(SearchFilter(activityFrom = later)))
        val extras = sameDay.copy(favoritesOnly = true, tags = setOf("Coast"), fromYear = 2009, minRating = 16,
            statuses = setOf(MOVIE_WATCHED))
        assertEquals(listOf(movie), ids(extras, "Coast"))
        assertTrue(ids(extras, "lighthouse").isEmpty())
        assertTrue(ids(SearchFilter(), "Venue").isEmpty())
        val session = games.games.first().single().sessions.single()
        val gameRef = MediaRef(MediaKind.GAME, game)
        management.trashEvent(gameRef, session.id)
        management.trash(setOf(ref))
        assertEquals(listOf(song, show).sorted(), ids(sameDay))
        management.restoreEvent(gameRef, session.id)
        assertEquals(listOf(song, show, game).sorted(), ids(sameDay))
        assertFailsWith<IllegalArgumentException> { SearchFilter(activityFrom = later, activityTo = day) }
        assertFailsWith<IllegalArgumentException> { SearchFilter(activityFrom = LocalDate(0, 1, 1)) }
    }
}
