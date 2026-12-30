package app.momently.data

import app.momently.media.*
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

class LibraryManagementTest {
    private val day = LocalDate(2024, 2, 29)

    private fun withDatabase(block: suspend (Path) -> Unit) = runBlocking {
        val folder = Files.createTempDirectory("momently-management")
        try {
            block(folder.resolve("test.db"))
        } finally {
            folder.toFile().deleteRecursively()
        }
    }

    private suspend fun <T> Path.useLibrary(block: suspend MediaLibrary.() -> T): T {
        val library = openMediaLibrary(this)
        return try { library.block() } finally { library.close() }
    }

    @Test
    fun albumEventTrashChecksEditionAndOwnerVisibilityAcrossReopen() = withDatabase { path ->
        val (ref, first, second) = path.useLibrary {
            val artist = music.saveArtist(null, ArtistDraft("Echo"))
            val album = music.saveAlbum(null, AlbumDraft("Rain", artist, "LP"))
            val reissue = music.saveAlbum(null, AlbumDraft("Rain", artist, "CD"))
            val owner = MediaRef(MediaKind.MUSIC, "album:$album")
            val other = MediaRef(MediaKind.MUSIC, "album:$reissue")
            val first = music.saveAlbumListen(album, null, day, "Morning")
            val second = music.saveAlbumListen(album, null, day, "Evening")
            assertFailsWith<IllegalStateException> { management.trashEvent(other, first) }
            management.trashEvent(owner, first)
            assertFailsWith<IllegalStateException> { management.trashEvent(owner, first) }
            assertFailsWith<IllegalStateException> { management.restoreEvent(other, first) }
            val row = management.trashedEvents.first().single()
            assertEquals(owner, row.ref)
            assertEquals(first, row.eventId)
            assertEquals("Rain", row.title)
            assertEquals(day, row.date)
            assertEquals("Morning", row.note)
            music.setAlbumTrashed(album, true)
            assertTrue(management.trashedEvents.first().isEmpty())
            assertFailsWith<IllegalStateException> { management.restoreEvent(owner, first) }
            assertFailsWith<IllegalStateException> { management.trashEvent(owner, second) }
            Triple(owner, first, second)
        }
        path.useLibrary {
            assertTrue(management.trashedEvents.first().isEmpty())
            val album = ref.id.removePrefix("album:")
            music.setAlbumTrashed(album, false)
            assertEquals(first, management.trashedEvents.first().single().eventId)
            management.restoreEvent(ref, first)
            assertFailsWith<IllegalStateException> { management.restoreEvent(ref, first) }
            music.setAlbumListenTrashed(second, true)
            assertEquals(second, management.trashedEvents.first().single().eventId)
            management.restoreEvent(ref, second)
            assertTrue(management.trashedEvents.first().isEmpty())
            assertEquals(listOf(second, first), music.albums.first().single { it.id == album }.listens.map { it.id })
        }
    }

    @Test
    fun allFourCollectionsRetainTagsAndHistoryAcrossTrashReopenAndBackup() = withDatabase { path ->
        val refs = path.useLibrary {
            movies.addMovie("Shared film", 2012, 15, WatchDraft(null, "Private"))
            val game = games.saveGame(null, GameDraft("Shared game", "PC", "Classic", priorMinutes = 50))
            games.logSession(game, day, 30)
            val show = series.addSeries(SeriesDraft("Shared show", note = "Season note"))
            series.recordEpisode(show, 1, 2, WatchDraft(day))
            series.saveProgress(show, 1, 2, 17)
            val song = music.addSong(SongDraft("Shared song", "Artist", "Album", 2))
            music.logListen(song, day, "Acoustic")

            val all = management.entries.first()
            assertEquals(4, all.size)
            assertTrue(all.all { it.events == 1 && !it.trashed })
            assertEquals(setOf("2012", "PC · Classic", "", "Artist · Album"), all.map { it.detail }.toSet())
            val refs = all.map { it.ref }.toSet()
            management.setFavorite(refs, true)
            management.addTag(refs, "  Replay_%!  ")
            management.addTag(refs, "Replay_%!")
            management.addTag(refs, "休闲")
            assertEquals(4, search("replay_%!").first().size)
            assertTrue(management.entries.first().all { it.favorite && it.tags == setOf("Replay_%!", "休闲") })
            management.trash(refs)
            refs
        }
        val archive = path.useLibrary {
            assertTrue(movies.entries.first().isEmpty())
            assertTrue(games.games.first().isEmpty())
            assertTrue(series.entries.first().isEmpty())
            assertTrue(music.songs.first().isEmpty())
            assertTrue(search("shared").first().isEmpty())
            assertTrue(search("休闲").first().isEmpty())
            assertTrue(management.entries.first().all { it.trashed })
            backup.exportJson().also { assertFalse(backup.preview(it).canRestore) }
        }
        path.resolveSibling("restored.db").useLibrary {
            assertEquals(4, backup.restore(archive).events)
            assertEquals(archive, backup.exportJson())
            assertTrue(management.entries.first().all { it.trashed && it.events == 1 })
            management.restore(refs)
            assertEquals("Private", movies.entries.first().single().watches.single().note)
            assertEquals(80L, games.games.first().single().totalMinutes)
            assertEquals(17, series.entries.first().single().seasons.single().episodes.single().progressMinutes)
            assertEquals("Acoustic", music.songs.first().single().listens.single().note)
            assertTrue(management.entries.first().all { it.favorite && !it.trashed })
            management.removeTag(refs, "休闲")
            management.setFavorite(refs, false)
            assertTrue(management.entries.first().all { !it.favorite && it.tags == setOf("Replay_%!") })
            assertEquals(4, search("shared").first().size)
            assertTrue(search("休闲").first().isEmpty())
        }
    }

    @Test
    fun staleSelectionsRollbackAsOneUnitAndInvalidArchiveCannotIntroduceOrphans() = withDatabase { path ->
        val archive = path.useLibrary {
            val film = MediaRef(MediaKind.MOVIE, movies.addMovie("Film", null, null, null))
            val game = MediaRef(MediaKind.GAME, games.saveGame(null, GameDraft("Game")))
            val stale = linkedSetOf(film, game)
            management.trash(setOf(game))
            assertFailsWith<IllegalStateException> { management.trash(stale) }
            assertFailsWith<IllegalStateException> { management.restore(linkedSetOf(game, film)) }
            assertFailsWith<IllegalStateException> { management.addTag(stale, "Rollback") }
            assertFailsWith<IllegalStateException> { management.setFavorite(stale, true) }
            assertFailsWith<IllegalStateException> { management.trash(setOf(film.copy(kind = MediaKind.SERIES))) }
            for (invalid in listOf("", " ", "A\nB", "A".repeat(MAX_TAG_LENGTH + 1))) {
                assertFailsWith<IllegalArgumentException> { management.addTag(setOf(film), invalid) }
            }
            val rows = management.entries.first()
            assertEquals(game, rows.single { it.trashed }.ref)
            assertTrue(rows.all { !it.favorite && it.tags.isEmpty() })
            management.addTag(setOf(film), "Archive")
            backup.exportJson()
        }
        path.resolveSibling("new.db").useLibrary {
            for (bad in listOf(
                archive.replace("\"kind\":\"MOVIE\"", "\"kind\":\"MUSIC\""),
                archive.replace("\"kind\":\"GAME\"", "\"kind\":\"SERIES\""),
                archive.replace("\"tag\":\"Archive\"", "\"tag\":\" \""),
            )) {
                assertNotEquals(archive, bad)
                assertFailsWith<IllegalArgumentException> { backup.restore(bad) }
                assertTrue(management.entries.first().isEmpty())
            }
        }
    }

    @Test
    fun hiddenServerLinksBlockReimportAndStaleWritesUntilRestored() = withDatabase { path ->
        path.useLibrary {
            val profile = ServerProfile("home", ServerKind.JELLYFIN, "Home", "https://example.org", "server", "user", "Ada")
            val items = listOf(
                RemoteItem("1", MediaKind.MOVIE, "Remote movie", favorite = true),
                RemoteItem("2", MediaKind.SERIES, "Remote series", favorite = true),
            )
            servers.save(profile)
            servers.apply(profile.id, "view", items.map { ImportChoice(it, null) })
            val prior = servers.bindings(profile.id)
            assertEquals(2, prior.size)
            val refs = prior.map { it.ref }.toSet()
            management.trash(refs)
            assertTrue(servers.bindings(profile.id).isEmpty())
            for (binding in prior) {
                assertTrue(servers.findLocal(binding.ref.kind, "Remote").isEmpty())
                val error = assertFailsWith<ServerFailure> { servers.commitFavorite(binding, true, pull = true) }
                assertEquals(ServerError.STALE, error.reason)
            }
            val preview = servers.preview(profile.id, items)
            assertTrue(preview.all { it.match == MatchKind.CONFLICT && it.candidates.isEmpty() })
            assertFailsWith<ServerFailure> { servers.apply(profile.id, "view", items.map { ImportChoice(it, null) }) }
            management.restore(refs)
            assertEquals(prior, servers.bindings(profile.id))
            assertTrue(servers.preview(profile.id, items).all { it.match == MatchKind.LINKED })
        }
    }

    @Test
    fun individualEventsRestoreWithoutResettingNewerProgressOrReorderingHistory() = withDatabase { path ->
        val archive = path.useLibrary {
            val movie = MediaRef(MediaKind.MOVIE, movies.addMovie("Film", null, 10, WatchDraft(null, "Unknown date")))
            val other = MediaRef(MediaKind.MOVIE, movies.addMovie("Another", null, null, null))
            val game = MediaRef(MediaKind.GAME, games.saveGame(null, GameDraft("Game", priorMinutes = 15)))
            games.logSession(game.id, day, 60)
            val show = MediaRef(MediaKind.SERIES, series.addSeries(SeriesDraft("Show")))
            series.recordEpisode(show.id, 1, 2, WatchDraft(day, "Rewatch"))
            val song = MediaRef(MediaKind.MUSIC, music.addSong(SongDraft("Song", "Artist")))
            music.logListen(song.id, day, "First")
            music.logListen(song.id, day, "Second")
            val watchId = movies.entries.first().single { it.id == movie.id }.watches.single().id
            assertFailsWith<IllegalStateException> { management.trashEvent(other, watchId) }
            management.trashEvent(movie, watchId)
            assertFailsWith<IllegalStateException> { management.trashEvent(movie, watchId) }
            management.trashEvent(game, games.games.first().single().sessions.single().id)
            val episode = series.entries.first().single().seasons.single().episodes.single()
            management.trashEvent(show, episode.watches.single().id)
            management.trashEvent(song, music.songs.first().single().listens.last().id)
            assertFalse(movies.entries.first().single { it.id == movie.id }.watched)
            assertEquals(15L, games.games.first().single().totalMinutes)
            assertEquals(0, series.entries.first().single().watchedCount)
            assertEquals("Second", music.songs.first().single().listens.single().note)
            assertEquals(1, management.entries.first().sumOf { it.events })
            movies.setPosition(movie.id, 987654L)
            series.saveProgress(show.id, 1, 2, 22)
            management.trash(setOf(show))
            assertEquals(3, management.trashedEvents.first().size)
            assertFailsWith<IllegalStateException> { management.restoreEvent(show, episode.watches.single().id) }
            management.restore(setOf(show))
            backup.exportJson()
        }
        path.resolveSibling("events.db").useLibrary {
            backup.restore(archive)
            val removed = management.trashedEvents.first()
            assertEquals(4, removed.size)
            assertEquals(60, removed.single { it.ref.kind == MediaKind.GAME }.minutes)
            assertEquals(2, removed.single { it.ref.kind == MediaKind.SERIES }.episode)
            assertEquals("Unknown date", removed.single { it.ref.kind == MediaKind.MOVIE }.note)
            for (row in removed) management.restoreEvent(row.ref, row.eventId)
            assertTrue(management.trashedEvents.first().isEmpty())
            val movie = movies.entries.first().single { it.title == "Film" }
            assertTrue(movie.watched)
            assertEquals(987654L, movie.positionTicks)
            assertNull(movie.watches.single().date)
            assertEquals(75L, games.games.first().single().totalMinutes)
            val episode = series.entries.first().single().seasons.single().episodes.single()
            assertTrue(episode.watched)
            assertEquals(22, episode.progressMinutes)
            assertEquals(listOf("Second", "First"), music.songs.first().single().listens.map { it.note })
        }
    }

    @Test
    fun removingSingleEventsUpdatesBindingChecksWithoutChangingServerSnapshot() = withDatabase { path ->
        path.useLibrary {
            val profile = ServerProfile("j", ServerKind.JELLYFIN, "Home", "https://example.org", "s", "u", "Ada")
            val film = RemoteItem("film", MediaKind.MOVIE, "Remote film", played = true)
            val show = RemoteItem("show", MediaKind.SERIES, "Remote show")
            servers.save(profile)
            servers.apply(profile.id, "view", listOf(ImportChoice(film, null), ImportChoice(show, null)))
            val movie = movies.entries.first().single()
            val seriesId = series.entries.first().single().id
            movies.addWatch(movie.id, WatchDraft(day))
            series.recordEpisode(seriesId, 1, 1, WatchDraft(day))
            val bindings = servers.bindings(profile.id)
            val filmBinding = bindings.single { it.ref.kind == MediaKind.MOVIE }
            val showBinding = bindings.single { it.ref.kind == MediaKind.SERIES }
            assertEquals(true, filmBinding.localPlayed)
            assertTrue(servers.episodeStates(showBinding).single().watched)
            management.trashEvent(filmBinding.ref, movies.entries.first().single().watches.single().id)
            management.trashEvent(showBinding.ref,
                series.entries.first().single().seasons.single().episodes.single().watches.single().id)
            val now = servers.bindings(profile.id).single { it.ref == filmBinding.ref }
            assertEquals(false, now.localPlayed)
            assertEquals(true, now.played)
            assertFalse(servers.episodeStates(showBinding).single().watched)
            assertFailsWith<ServerFailure> { servers.commitPlayed(filmBinding, pull = false) }
            for (row in management.trashedEvents.first()) management.restoreEvent(row.ref, row.eventId)
            assertEquals(bindings, servers.bindings(profile.id))
            assertTrue(servers.episodeStates(showBinding).single().watched)
        }
    }
}
