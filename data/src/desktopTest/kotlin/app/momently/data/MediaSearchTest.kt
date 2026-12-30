package app.momently.data

import app.momently.media.GameDraft
import app.momently.media.MediaHit
import app.momently.media.ProgressFilter
import app.momently.media.MediaKind
import app.momently.media.MediaLibrary
import app.momently.media.MediaRef
import app.momently.media.SearchFilter
import app.momently.media.SeriesDraft
import app.momently.media.SongDraft
import app.momently.media.WatchDraft
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate

class MediaSearchTest {
    private suspend fun withLibrary(block: suspend MediaLibrary.() -> Unit) {
        val dir = Files.createTempDirectory("momently-search")
        try {
            val library = openMediaLibrary(dir.resolve("library.db"))
            try {
                library.block()
            } finally {
                library.close()
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun findsEachEntryOnceWithoutLoadingHistory() = runTest {
        withLibrary {
            val movieId = movies.addMovie("Dawn", 1982, null, WatchDraft(null, "hidden event"))
            movies.addWatch(movieId, WatchDraft(null, "hidden event"))
            val gameId = games.saveGame(null, GameDraft("Dawn", "Switch", "Deluxe", notes = "风景"))
            val seriesId = series.addSeries(SeriesDraft("Dawn", note = "风景"))
            val songId = music.addSong(SongDraft("Dawn", "云海", "山间", note = "风景"))
            repeat(2) { music.logListen(songId, LocalDate(2024, 1, 1), "hidden event") }

            val hits = search("  aWn ").first()
            assertEquals(4, hits.size)
            assertEquals(
                setOf(
                    MediaHit(MediaKind.MOVIE, movieId, "Dawn", "1982"),
                    MediaHit(MediaKind.GAME, gameId, "Dawn", "Switch · Deluxe"),
                    MediaHit(MediaKind.SERIES, seriesId, "Dawn", ""),
                    MediaHit(MediaKind.MUSIC, songId, "Dawn", "云海 · 山间", lastActivity = LocalDate(2024, 1, 1)),
                ),
                hits.toSet(),
            )
            assertEquals(movieId, search("1982").first().single().id)
            assertEquals(gameId, search("swItch").first().single().id)
            assertEquals(gameId, search("luxe").first().single().id)
            assertEquals(songId, search("云").first().single().id)
            assertEquals(songId, search("山间").first().single().id)
            assertEquals(setOf(gameId, songId, seriesId), search("风景").first().map { it.id }.toSet())
            assertTrue(search("hidden event").first().isEmpty())
        }
    }

    @Test
    fun combinesKindRatingYearTagsAndFavoritesEvenWithoutKeywords() = runTest {
        withLibrary {
            val film = MediaRef(MediaKind.MOVIE, movies.addMovie("Wave", 2003, 15, null))
            val game = MediaRef(MediaKind.GAME, games.saveGame(null, GameDraft("Wave", rating = 20)))
            val zero = movies.addMovie("Wave", null, 0, null)
            movies.addMovie("Wave unknown", 2003, null, null)
            management.setFavorite(setOf(film, game), true)
            management.addTag(setOf(film, game), "100%")
            management.addTag(setOf(film), "Blue")
            val criteria = SearchFilter(
                setOf(MediaKind.MOVIE, MediaKind.GAME), favoritesOnly = true,
                minRating = 15, maxRating = 20, tags = setOf("100%"),
            )
            assertEquals(setOf(film.id, game.id), search(" ", criteria).first().map { it.id }.toSet())
            val movie = search("wav", criteria.copy(fromYear = 2003, toYear = 2003)).first().single()
            assertTrue(movie.favorite)
            assertEquals(15, movie.rating)
            assertEquals(movie, search("", criteria.copy(tags = setOf("100%", "Blue"))).first().single())
            assertTrue(search("", criteria.copy(toYear = 2002)).first().isEmpty())
            assertEquals(game.id, search("", criteria.copy(kinds = setOf(MediaKind.GAME))).first().single().id)
            assertEquals(zero, search("", SearchFilter(maxRating = 0)).first().single().id)
            assertEquals(2, search("100%").first().size)
            assertEquals(listOf("100%", "Blue"), searchTags.first())
            management.trash(setOf(film))
            assertEquals(listOf("100%"), searchTags.first())
            assertTrue(search("", SearchFilter(tags = setOf("Blue"))).first().isEmpty())
        }
    }

    @Test
    fun treatsWildcardsLiterallyAndReactsToMetadataEdits() = runTest {
        withLibrary {
            val movieId = movies.addMovie("100%_!", null, null, null)
            val songId = music.addSong(SongDraft("100xyz", "Night"))
            assertTrue(search("  ").first().isEmpty())
            for (term in listOf("%", "_", "!", "%_!")) {
                assertEquals(MediaHit(MediaKind.MOVIE, movieId, "100%_!", ""), search(term).first().single())
            }
            val snapshots = search("night").onEach { hits ->
                if (hits.isNotEmpty()) music.editSong(songId, SongDraft("100xyz", "Day"))
            }.take(2).toList()
            assertEquals(MediaHit(MediaKind.MUSIC, songId, "100xyz", "Night"), snapshots.first().single())
            assertTrue(snapshots.last().isEmpty())
        }
    }

    @Test
    fun quickFiltersCountDistinctRegularEpisodesAndIgnoreRemovedDates() = runTest {
        withLibrary {
            val show = series.addSeries(SeriesDraft("Station"))
            val day = LocalDate(2025, 5, 4)
            series.recordEpisode(show, 1, 1, WatchDraft(day))
            series.recordEpisode(show, 1, 1, WatchDraft(day))
            series.recordEpisode(show, 0, 1, WatchDraft(day))
            val active = SearchFilter(progress = ProgressFilter.ACTIVE)
            val finished = SearchFilter(progress = ProgressFilter.FINISHED)
            assertEquals(1L, search("", active).first().single().watchedEpisodes)
            assertEquals(emptyList(), search("", finished).first())
            series.saveSeasonDetails(show, 1, 1)
            assertEquals(day, search("", finished).first().single().lastActivity)
            assertEquals(emptyList(), search("", active).first())
            val id = movies.addMovie("Station", 2000, null, WatchDraft(day))
            val watch = movies.entries.first().single().watches.single()
            management.trashEvent(MediaRef(MediaKind.MOVIE, id), watch.id)
            assertEquals(null, search("Station").first().single { it.id == id }.lastActivity)
        }
    }
}
