package app.momently.data

import app.momently.media.*
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import kotlin.test.*
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class ServerStoreTest {
    private val emby = ServerProfile("e", ServerKind.EMBY, "Home", "https://example.org/emby", "s", "u", "Ada")
    private val jelly = emby.copy(id = "j", kind = ServerKind.JELLYFIN, baseUrl = "https://example.net")
    private val movie = RemoteItem(
        "42", MediaKind.MOVIE, "Film", 2002, mapOf("Tmdb" to "147", "IMDb" to "tt1234567"),
        favorite = true, played = true, positionTicks = 125_000_000,
    )
    private val seriesItem = RemoteItem("42", MediaKind.SERIES, "A show", externalIds = mapOf("Tmdb" to "147"))

    private fun withDatabase(block: suspend (Path) -> Unit) = runBlocking {
        val directory = Files.createTempDirectory("momently-server")
        try {
            block(directory.resolve("library.db"))
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    private suspend fun <T> Path.useLibrary(block: suspend MediaLibrary.() -> T): T {
        val library = openMediaLibrary(this)
        return try {
            library.block()
        } finally {
            library.close()
        }
    }

    private suspend fun ServerStore.match(profile: ServerProfile, item: RemoteItem) =
        preview(profile.id, listOf(item)).single()

    @Test
    fun profilesAreScopedByServiceInstanceAndAccountWithoutCredentialsInBackups() = withDatabase { path ->
        val otherUser = emby.copy(id = "b", userId = "u2")
        val otherServer = emby.copy(id = "c", serverId = "s2")
        path.useLibrary {
            for (profile in listOf(emby, jelly, otherServer, otherUser)) servers.save(profile)
            val duplicate = assertFailsWith<ServerFailure> { servers.save(emby.copy(id = "copy")) }
            assertEquals(ServerError.DUPLICATE, duplicate.reason)
            assertFailsWith<ServerFailure> { servers.save(emby.copy(userId = "unrelated")) }
            for (url in listOf("https://user:password@example.org", "https://example.org?token=secret")) {
                assertEquals(ServerError.ADDRESS, assertFailsWith<ServerFailure> {
                    servers.save(emby.copy(baseUrl = url))
                }.reason)
            }
            servers.apply(emby.id, "films", listOf(ImportChoice(movie, null)))
            servers.save(emby.copy(name = "Renamed"))
            val exported = backup.exportJson()
            assertFalse(exported.contains(emby.baseUrl))
            assertFalse(exported.contains(emby.username))
        }
        path.useLibrary {
            assertEquals(4, servers.profiles.first().size)
            assertEquals("Renamed", servers.profiles.first().single { it.id == emby.id }.name)
            assertEquals(MatchKind.LINKED, servers.match(emby, movie).match)
            for (profile in listOf(jelly, otherServer, otherUser)) {
                assertEquals(MatchKind.EXTERNAL, servers.match(profile, movie).match)
                assertEquals(MatchKind.NEW, servers.match(profile, movie.copy(title = "Other", externalIds = emptyMap())).match)
            }
            servers.remove(emby.id)
            assertTrue(servers.bindings(emby.id).isEmpty())
            assertEquals(MatchKind.SUGGESTED, servers.match(jelly, movie).match)
            assertEquals("Film", movies.entries.first().single().title)
        }
    }

    @Test
    fun explicitlyLinksPersonalEntriesAndOnlyRefreshesRemoteSnapshots() = withDatabase { path ->
        path.useLibrary {
            servers.save(emby)
            val id = movies.addMovie("Film", 2002, 13, WatchDraft(null, "Private note"))
            val before = movies.entries.first()
            val row = servers.preview(emby.id, listOf(movie, movie)).single()
            assertEquals(MatchKind.SUGGESTED, row.match)
            assertEquals(MatchKind.NEW, servers.match(emby, movie.copy(year = 1992)).match)
            assertTrue(servers.bindings(emby.id).isEmpty())
            val choice = ImportChoice(movie, id, row)
            assertEquals(ImportResult(0, 1, 0), servers.apply(emby.id, "films", listOf(choice, choice)))
            val binding = servers.bindings(emby.id).single()
            assertEquals(listOf(binding), servers.movieSources(id).first())
            assertTrue(servers.movieSources("another-movie").first().isEmpty())
            assertEquals(setOf(id), servers.movieDifferences.first())
            assertFalse(binding.localFavorite)
            assertEquals(true, binding.remoteFavorite)
            assertEquals(true, binding.played)
            assertEquals(movie.positionTicks, binding.positionTicks)
            val changed = movie.copy(title = "Changed title", favorite = false, positionTicks = 0)
            assertEquals(MatchKind.LINKED, servers.match(emby, changed).match)
            assertEquals(ImportResult(0, 0, 1), servers.apply(emby.id, "another", listOf(ImportChoice(changed, id))))
            assertEquals("Changed title", servers.bindings(emby.id).single().remoteTitle)
            assertTrue(servers.movieDifferences.first().isEmpty())
            assertFailsWith<ServerFailure> { servers.apply(emby.id, "films", listOf(ImportChoice(movie, null))) }
            assertEquals(before, movies.entries.first())
        }
    }

    @Test
    fun sharesValidExternalIdsAcrossServersButNeverAcrossKindsOrAmbiguousEditions() = withDatabase { path ->
        path.useLibrary {
            servers.save(emby)
            servers.save(jelly)
            val choice = ImportChoice(movie, null)
            assertEquals(ImportResult(1, 0, 0), servers.apply(emby.id, "films", listOf(choice, choice)))
            val other = movie.copy(title = "译名", externalIds = mapOf("imdb" to "tt1234567"))
            val row = servers.match(jelly, other)
            assertEquals(MatchKind.EXTERNAL, row.match)
            assertEquals(movies.entries.first().single().id, row.candidates.single().id)
            assertEquals(MatchKind.NEW, servers.match(emby, seriesItem).match)
            val invalid = other.copy(externalIds = mapOf("IMDb" to "unknown", "Tmdb" to "0"))
            servers.apply(jelly.id, "films", listOf(ImportChoice(invalid, null)))
            assertEquals(MatchKind.NEW, servers.match(emby, invalid.copy(id = "unrelated", title = "Other")).match)
            servers.apply(emby.id, "cuts", listOf(ImportChoice(movie.copy(id = "43"), null)))
            assertEquals(MatchKind.AMBIGUOUS, servers.match(jelly, other.copy(id = "44")).match)
            val seriesId = series.addSeries(SeriesDraft("Local show"))
            enrichment.link(MediaRef(MediaKind.SERIES, seriesId), MetadataCandidate(
                ProviderId.TVMAZE, "87", "Title", "", "en", "https://www.tvmaze.com/shows/87",
            ))
            val tv = seriesItem.copy(externalIds = mapOf("tvmaze" to "87"))
            assertEquals(seriesId, servers.match(emby, tv).candidates.single().id)
        }
    }

    @Test
    fun staleSecondChoiceRollsBackEntireImport() = withDatabase { path ->
        path.useLibrary {
            servers.save(emby)
            val matches = servers.preview(emby.id, listOf(movie, seriesItem))
            assertTrue(matches.all { it.match == MatchKind.NEW })
            val choices = matches.map { ImportChoice(it.item, null, it) }
            series.addSeries(SeriesDraft(seriesItem.title))
            assertEquals(ServerError.STALE, assertFailsWith<ServerFailure> {
                servers.apply(emby.id, "library", choices)
            }.reason)
            assertTrue(movies.entries.first().isEmpty())
            assertTrue(servers.bindings(emby.id).isEmpty())
            assertEquals(1, series.entries.first().size)
        }
    }

    @Test
    fun favoriteChangesAndUnlinkAreScopedAndRejectStaleBaselines() = withDatabase { path ->
        path.useLibrary {
            servers.save(emby)
            servers.save(jelly)
            servers.apply(emby.id, "mixed", listOf(ImportChoice(movie, null), ImportChoice(seriesItem, null)))
            val bindings = servers.bindings(emby.id)
            val film = bindings.single { it.ref.kind == MediaKind.MOVIE }
            val show = bindings.single { it.ref.kind == MediaKind.SERIES }
            assertTrue(movies.entries.first().single().watches.isEmpty())
            servers.apply(jelly.id, "films", listOf(ImportChoice(movie.copy(favorite = false), film.ref.id)))
            servers.commitFavorite(film, true, pull = true)
            assertTrue(movies.entries.first().single().favorite)
            assertEquals(false, servers.bindings(jelly.id).single().remoteFavorite)
            assertFailsWith<ServerFailure> { servers.commitFavorite(film, false, pull = true) }
            assertFailsWith<ServerFailure> { servers.unlink(film) }
            val push = servers.bindings(jelly.id).single()
            servers.commitFavorite(push, true, pull = false)
            assertEquals(push.copy(remoteFavorite = true), servers.bindings(jelly.id).single())
            assertFailsWith<ServerFailure> { servers.commitFavorite(push, false, pull = true) }
            servers.commitFavorite(show, true, pull = true)
            assertTrue(series.entries.first().single().details.favorite)
            servers.unlink(servers.bindings(jelly.id).single())
            assertTrue(servers.bindings(jelly.id).isEmpty())
            assertEquals(2, servers.bindings(emby.id).size)
            assertTrue(movies.entries.first().single().favorite)
        }
    }

    @Test
    fun neverPreselectsConflictingIdsOrAdditionalCuts() = withDatabase { path ->
        path.useLibrary {
            servers.save(emby)
            servers.save(jelly)
            val alternate = movie.copy(id = "43", title = "Extended cut")
            val preview = servers.preview(emby.id, listOf(movie, alternate))
            assertTrue(preview.all { it.match == MatchKind.AMBIGUOUS })
            servers.apply(emby.id, "films", listOf(ImportChoice(movie, null, preview.first())))
            assertEquals(MatchKind.SUGGESTED, servers.match(emby, alternate).match)
            val conflict = movie.copy(externalIds = mapOf("tmdb" to "147", "imdb" to "tt2345678"))
            assertEquals(MatchKind.SUGGESTED, servers.match(jelly, conflict).match)
            assertEquals(MatchKind.SUGGESTED, servers.match(jelly, movie.copy(year = 2015)).match)
            val secondMovie = movie.copy(id = "44", title = "Second", externalIds = mapOf("imdb" to "tt2345678"))
            servers.apply(emby.id, "films", listOf(ImportChoice(secondMovie, null)))
            val ambiguous = servers.match(jelly, conflict)
            assertEquals(MatchKind.AMBIGUOUS, ambiguous.match)
            assertEquals(setOf("Film", "Second"), ambiguous.candidates.map { it.title }.toSet())
            assertEquals(ServerError.DUPLICATE, assertFailsWith<ServerFailure> {
                servers.preview(jelly.id, listOf(movie, conflict))
            }.reason)
        }
    }

    @Test
    fun malformedAndContradictoryAliasesDoNotBecomeMatchEvidence() = withDatabase { path ->
        path.useLibrary {
            servers.save(emby)
            servers.save(jelly)
            val malformed = movie.copy(externalIds = mapOf(
                "imdb" to "tt0000000", "tvdb" to "null", "tmdb" to "147", "TMDb" to "148",
                "wikidata" to "Q0", "unknown" to "12345",
            ))
            servers.apply(emby.id, "films", listOf(ImportChoice(malformed, null)))
            for ((source, value) in malformed.externalIds) {
                val candidate = movie.copy(title = "Other", externalIds = mapOf(source to value))
                assertEquals(MatchKind.NEW, servers.match(jelly, candidate).match)
            }
        }
    }

    @Test
    fun localDeletionClearsBothServersWithoutLeavingIdentityEvidence() = withDatabase { path ->
        val before = path.useLibrary {
            servers.save(emby)
            servers.save(jelly)
            val items = listOf(movie, seriesItem)
            servers.apply(emby.id, "all", items.map { ImportChoice(it, null) })
            val choices = servers.preview(jelly.id, items).map { ImportChoice(it.item, it.candidates.single().id, it) }
            servers.apply(jelly.id, "all", choices)
            servers.bindings(emby.id)
        }
        DriverManager.getConnection("jdbc:sqlite:$path").use { db ->
            db.createStatement().use {
                it.execute("PRAGMA foreign_keys = ON")
                it.execute("DELETE FROM movie")
                it.execute("DELETE FROM tv_series")
                it.executeQuery("SELECT COUNT(*) FROM server_external").use { rows ->
                    assertTrue(rows.next())
                    assertEquals(0, rows.getInt(1))
                }
            }
        }
        path.useLibrary {
            for (profile in listOf(emby, jelly)) {
                assertTrue(servers.bindings(profile.id).isEmpty())
                assertTrue(servers.preview(profile.id, listOf(movie, seriesItem)).all { it.match == MatchKind.NEW })
            }
            for (binding in before) {
                assertEquals(ServerError.STALE, assertFailsWith<ServerFailure> {
                    servers.commitFavorite(binding, true, pull = true)
                }.reason)
            }
        }
    }

    @Test
    fun simultaneousConfirmationsCreateOnceAndRejectTheOutdatedPreview() = withDatabase { path ->
        path.useLibrary {
            servers.save(emby)
            val choice = ImportChoice(movie, null, servers.match(emby, movie))
            val results = coroutineScope {
                List(2) {
                    async {
                        try {
                            servers.apply(emby.id, "films", listOf(choice))
                            null
                        } catch (failure: ServerFailure) {
                            failure.reason
                        }
                    }
                }.awaitAll()
            }
            assertEquals(1, results.count { it == null })
            assertEquals(1, results.count { it == ServerError.STALE })
            assertEquals(1, servers.bindings(emby.id).size)
            assertEquals(1, movies.entries.first().size)
        }
    }

    @Test
    fun adoptingPlayedOnlyMarksMovieStatusWithoutInventingHistoryOrTouchingOtherServers() = withDatabase { path ->
        path.useLibrary {
            servers.save(emby)
            servers.save(jelly)
            servers.apply(emby.id, "all", listOf(ImportChoice(movie, null), ImportChoice(seriesItem, null)))
            val initial = servers.bindings(emby.id)
            val show = initial.single { it.ref.kind == MediaKind.SERIES }
            assertNull(show.localPlayed)
            assertEquals(ServerError.UNSUPPORTED, assertFailsWith<ServerFailure> {
                servers.commitPlayed(show, pull = true)
            }.reason)
            val film = initial.single { it.ref.kind == MediaKind.MOVIE }
            assertEquals(false, film.localPlayed)
            servers.apply(jelly.id, "films", listOf(ImportChoice(movie.copy(played = false, positionTicks = 0), film.ref.id)))
            val before = movies.entries.first().single()
            assertFailsWith<ServerFailure> { servers.commitPlayed(film, pull = false) }
            servers.commitPlayed(film, pull = true)
            assertEquals(before.copy(seenWithoutHistory = true), movies.entries.first().single())
            assertFailsWith<ServerFailure> { servers.commitPlayed(film, pull = true) }
            assertEquals(film.copy(localPlayed = true), servers.bindings(emby.id).single { it.ref == film.ref })
            assertEquals(false, servers.bindings(jelly.id).single().played)
        }
        path.useLibrary {
            val film = movies.entries.first().single()
            assertTrue(film.watched)
            assertTrue(film.watches.isEmpty())
            val binding = servers.bindings(jelly.id).single()
            assertEquals(true, binding.localPlayed)
            servers.commitPlayed(binding, pull = false)
            assertEquals(binding.copy(played = true), servers.bindings(jelly.id).single())
            assertEquals(film, movies.entries.first().single())
        }
    }

    @Test
    fun realViewingInvalidatesPlayedPreviewAndPushPreservesTheEvent() = withDatabase { path ->
        path.useLibrary {
            servers.save(jelly)
            servers.apply(jelly.id, "films", listOf(ImportChoice(movie.copy(played = false, positionTicks = 0), null)))
            val stale = servers.bindings(jelly.id).single()
            movies.addWatch(stale.ref.id, WatchDraft(null, "Private note"))
            assertEquals(ServerError.STALE, assertFailsWith<ServerFailure> {
                servers.commitPlayed(stale, pull = true)
            }.reason)
            val updated = servers.bindings(jelly.id).single()
            assertEquals(true, updated.localPlayed)
            val before = movies.entries.first().single()
            assertFalse(before.seenWithoutHistory)
            servers.commitPlayed(updated, pull = false)
            assertEquals(before, movies.entries.first().single())
            assertEquals(updated.copy(played = true), servers.bindings(jelly.id).single())
        }
    }

    @Test
    fun checkpointsSurviveReopeningAndStayPrivateToEachAccountAndView() = withDatabase { path ->
        val first = ImportCheckpoint(40, "skipped-last-item")
        val second = ImportCheckpoint(80, "second-page-boundary")
        val other = emby.copy(id = "other", userId = "another")
        path.useLibrary {
            servers.save(emby)
            servers.save(other)
            servers.apply(emby.id, "films", listOf(ImportChoice(movie, null)), first)
            servers.apply(emby.id, "shows", listOf(ImportChoice(seriesItem, null)), first)
            val json = backup.exportJson()
            assertEquals(ImportResult(0, 0, 0), servers.apply(emby.id, "films", emptyList(), second))
            servers.apply(other.id, "films", emptyList(), first)
            assertEquals(json, backup.exportJson())
            assertFalse(json.contains(first.lastRemoteId))
        }
        path.useLibrary {
            assertEquals(mapOf("films" to second, "shows" to first), servers.checkpoints(emby.id))
            assertEquals(mapOf("films" to first), servers.checkpoints(other.id))
            servers.apply(emby.id, "films", emptyList(), null)
            assertEquals(mapOf("shows" to first), servers.checkpoints(emby.id))
            servers.remove(emby.id)
            assertTrue(servers.checkpoints(emby.id).isEmpty())
            assertEquals(mapOf("films" to first), servers.checkpoints(other.id))
            assertEquals(1, movies.entries.first().size)
        }
    }

    @Test
    fun staleOrInvalidPageDoesNotAdvanceOrClearTheSavedPosition() = withDatabase { path ->
        path.useLibrary {
            servers.save(emby)
            val saved = ImportCheckpoint(40, "boundary")
            servers.apply(emby.id, "mixed", emptyList(), saved)
            val choices = servers.preview(emby.id, listOf(movie, seriesItem)).map { ImportChoice(it.item, null, it) }
            series.addSeries(SeriesDraft(seriesItem.title))
            for (checkpoint in listOf(ImportCheckpoint(80, "new-boundary"), null)) {
                assertEquals(ServerError.STALE, assertFailsWith<ServerFailure> {
                    servers.apply(emby.id, "mixed", choices, checkpoint)
                }.reason)
            }
            for (invalid in listOf(ImportCheckpoint(0, "id"), ImportCheckpoint(1, "unsafe?token=secret"))) {
                assertFailsWith<ServerFailure> { servers.apply(emby.id, "mixed", emptyList(), invalid) }
            }
            assertEquals(mapOf("mixed" to saved), servers.checkpoints(emby.id))
            assertTrue(movies.entries.first().isEmpty())
            assertTrue(servers.bindings(emby.id).isEmpty())
        }
    }

    @Test
    fun failedCheckpointWriteRollsBackPageRecordsAndLinks() = withDatabase { path ->
        val saved = ImportCheckpoint(40, "item-40")
        path.useLibrary {
            servers.save(emby)
            servers.apply(emby.id, "films", emptyList(), saved)
        }
        DriverManager.getConnection("jdbc:sqlite:$path").use { db ->
            db.createStatement().use {
                it.execute("CREATE TRIGGER stop_page BEFORE INSERT ON server_checkpoint BEGIN SELECT RAISE(ABORT, 'test'); END")
            }
        }
        path.useLibrary {
            assertFailsWith<java.sql.SQLException> {
                servers.apply(emby.id, "films", listOf(ImportChoice(movie, null)), ImportCheckpoint(80, "item-80"))
            }
            assertEquals(mapOf("films" to saved), servers.checkpoints(emby.id))
            assertTrue(movies.entries.first().isEmpty())
            assertTrue(servers.bindings(emby.id).isEmpty())
        }
    }

    private val firstEpisode = RemoteEpisode("e1", 1, 1, "Remote title", true, 1_799_999_999L)

    private suspend fun MediaLibrary.boundShow(): ServerBinding {
        servers.save(jelly)
        servers.apply(jelly.id, "shows", listOf(ImportChoice(seriesItem, null)))
        return servers.bindings(jelly.id).single()
    }

    @Test
    fun importedEpisodeMarksAndRewatchProgressRoundTripWithoutHistory() = withDatabase { path ->
        val binding = path.useLibrary {
            val show = boundShow()
            assertTrue(servers.episodeStates(show).isEmpty())
            val episodes = listOf(
                firstEpisode, firstEpisode.copy(id = "s", season = 0, positionTicks = null),
                firstEpisode.copy(id = "e2", number = 2, played = false, positionTicks = 600_000_000),
                firstEpisode.copy(id = "e3", number = 3, played = null, positionTicks = null),
            )
            assertEquals(4, servers.addEpisodes(show, episodes))
            show
        }
        val json = path.useLibrary {
            assertEquals(listOf(
                LocalEpisode(0, 1, true, 0), LocalEpisode(1, 1, true, 2),
                LocalEpisode(1, 2, false, 1), LocalEpisode(1, 3, false, 0),
            ), servers.episodeStates(binding))
            val show = series.entries.first().single()
            assertEquals(1, show.watchedCount)
            assertTrue(show.seasons.flatMap { it.episodes }.all { it.watches.isEmpty() })
            assertTrue(show.seasons.flatMap { it.episodes }.all { it.title == firstEpisode.title })
            backup.exportJson().also { assertTrue(it.contains(firstEpisode.title)) }
        }
        path.resolveSibling("restored.db").useLibrary {
            assertEquals(0, backup.restore(json).events)
            assertEquals(json, backup.exportJson())
            val show = series.entries.first().single()
            assertEquals(1, show.watchedCount)
            val episode = show.seasons.last().episodes.first()
            assertTrue(episode.seenWithoutHistory)
            assertEquals(firstEpisode.title, episode.title)
            series.clearSeenFlag(episode.id)
            val updated = series.entries.first().single()
            assertEquals(0, updated.watchedCount)
            assertEquals(episode.copy(seenWithoutHistory = false), updated.seasons.last().episodes.first())
            assertFailsWith<IllegalStateException> { series.clearSeenFlag(episode.id) }
        }
    }

    @Test
    fun episodeTitlesSurviveUnlinkAndBackupWithoutServerIdentifiersOrAuthenticationData() = withDatabase { path ->
        val json = path.useLibrary {
            val show = boundShow()
            val rows = listOf(
                firstEpisode.copy(id = "private-remote-episode", title = "  第一章  "),
                firstEpisode.copy(id = "secret-identifier", number = 2, title = "secret-identifier"),
                firstEpisode.copy(id = "third", number = 3, title = "https://example.net/?api_key=private-value"),
                firstEpisode.copy(id = "fourth", number = 4, title = "X-Emby-Token: private-value"),
            )
            assertEquals(4, servers.addEpisodes(show, rows))
            val snapshot = backup.exportJson()
            for (value in listOf("private-remote-episode", "secret-identifier", "private-value", jelly.baseUrl)) {
                assertFalse(snapshot.contains(value))
            }
            servers.unlink(show)
            assertEquals(snapshot, backup.exportJson())
            snapshot
        }
        path.resolveSibling("offline.db").useLibrary {
            backup.restore(json)
            val episodes = series.entries.first().single().seasons.single().episodes
            assertEquals(listOf("第一章", "", "", ""), episodes.map { it.title })
            assertTrue(servers.profiles.first().isEmpty())
        }
    }

    @Test
    fun existingEpisodesOrHistoryCannotBeOverwrittenByImportOrUndo() = withDatabase { path ->
        path.useLibrary {
            val show = boundShow()
            servers.addEpisodes(show, listOf(firstEpisode))
            val id = series.entries.first().single().seasons.single().episodes.single().id
            series.recordEpisode(show.ref.id, 1, 1, WatchDraft(null, "Private"))
            series.saveProgress(show.ref.id, 1, 1, 18)
            series.saveEpisodeDetails(show.ref.id, 1, 1, "Local edit", null)
            series.saveProgress(show.ref.id, 1, 2, 0)
            val before = series.entries.first()
            assertFailsWith<IllegalStateException> { series.clearSeenFlag(id) }
            for (number in 1..2) {
                val page = listOf(firstEpisode.copy(id = "new", season = 2), firstEpisode.copy(number = number))
                assertEquals(ServerError.STALE, assertFailsWith<ServerFailure> {
                    servers.addEpisodes(show, page)
                }.reason)
            }
            assertEquals(before, series.entries.first())
            assertEquals(listOf(LocalEpisode(1, 1, true, 18), LocalEpisode(1, 2, false, 0)), servers.episodeStates(show))
        }
    }

    @Test
    fun episodeImportRejectsDuplicateRowsInvalidBoundsAndStaleBindings() = withDatabase { path ->
        path.useLibrary {
            val show = boundShow()
            for (other in listOf(firstEpisode.copy(number = 2), firstEpisode.copy(id = "duplicate"))) {
                assertEquals(ServerError.DUPLICATE, assertFailsWith<ServerFailure> {
                    servers.addEpisodes(show, listOf(firstEpisode, other))
                }.reason)
            }
            for (invalid in listOf(
                firstEpisode.copy(season = -1), firstEpisode.copy(number = 0),
                firstEpisode.copy(title = " "), firstEpisode.copy(title = "x".repeat(513)),
                firstEpisode.copy(positionTicks = -1), firstEpisode.copy(positionTicks = Long.MAX_VALUE),
            )) {
                assertEquals(ServerError.RESPONSE, assertFailsWith<ServerFailure> {
                    servers.addEpisodes(show, listOf(invalid))
                }.reason)
            }
            assertTrue(series.entries.first().single().seasons.isEmpty())
            servers.unlink(show)
            assertFailsWith<ServerFailure> { servers.episodeStates(show) }
            assertFailsWith<ServerFailure> { servers.addEpisodes(show, listOf(firstEpisode)) }
            assertTrue(series.entries.first().single().seasons.isEmpty())
        }
    }

    @Test
    fun localTitleSearchIsLiteralBoundedAndSeparatesMovieAndSeries() = withDatabase { path ->
        path.useLibrary {
            val movieId = movies.addMovie("远岸 100%_! Dawn", 1999, null, null)
            val showId = series.addSeries(SeriesDraft("远岸 100%_! Dawn"))
            movies.addMovie("远岸 10000 Dawn", 2000, null, null)
            assertEquals(listOf(LocalMatch(movieId, "远岸 100%_! Dawn", 1999)),
                servers.findLocal(MediaKind.MOVIE, " 100%_! dAWn "))
            assertEquals(listOf(LocalMatch(showId, "远岸 100%_! Dawn")),
                servers.findLocal(MediaKind.SERIES, "远岸"))
            assertTrue(servers.findLocal(MediaKind.MOVIE, "   ").isEmpty())
            assertTrue(servers.findLocal(MediaKind.GAME, "Dawn").isEmpty())
            repeat(27) { movies.addMovie("Dawn $it", null, null, null) }
            assertEquals(25, servers.findLocal(MediaKind.MOVIE, "dawn").size)
        }
    }

    @Test
    fun translatedTitlesRequireExplicitCurrentLocalSelectionAndCannotRebind() = withDatabase { path ->
        path.useLibrary {
            servers.save(emby)
            val id = movies.addMovie("另一种译名", 1999, 18, WatchDraft(null, "Keep this note"))
            val showId = series.addSeries(SeriesDraft("另一种译名"))
            val selected = servers.findLocal(MediaKind.MOVIE, "译名").single()
            val show = servers.findLocal(MediaKind.SERIES, "译名").single()
            assertEquals(showId, show.id)
            val row = servers.match(emby, movie)
            assertEquals(MatchKind.NEW, row.match)
            val choice = ImportChoice(movie, id, row, selected)
            suspend fun stale(invalid: ImportChoice) {
                assertEquals(ServerError.STALE, assertFailsWith<ServerFailure> {
                    servers.apply(emby.id, "films", listOf(invalid))
                }.reason)
            }
            stale(choice.copy(expected = null))
            stale(choice.copy(localId = null))
            stale(choice.copy(localId = "different"))
            stale(choice.copy(localId = show.id, manual = show))
            stale(choice.copy(manual = selected.copy(year = 2002)))
            movies.editMovie(id, "更新后的译名", 1999)
            stale(choice)
            assertTrue(servers.bindings(emby.id).isEmpty())
            val current = servers.findLocal(MediaKind.MOVIE, "译名").single()
            val before = movies.entries.first()
            assertEquals(ImportResult(0, 1, 0),
                servers.apply(emby.id, "films", listOf(choice.copy(manual = current))))
            assertEquals(id, servers.bindings(emby.id).single().ref.id)
            assertEquals(before, movies.entries.first())
            val linked = servers.match(emby, movie)
            assertEquals(MatchKind.LINKED, linked.match)
            stale(choice.copy(expected = linked, manual = current))
        }
    }

    @Test
    fun conflictingScopedIdentitiesBlockRefreshEvenAfterPartialResponses() = withDatabase { path ->
        path.useLibrary {
            servers.save(emby)
            servers.save(jelly)
            servers.apply(emby.id, "films", listOf(ImportChoice(movie, null)))
            val id = servers.bindings(emby.id).single().ref.id
            val partial = movie.copy(year = null, externalIds = emptyMap())
            servers.apply(emby.id, "films", listOf(ImportChoice(partial, id)))
            val before = servers.bindings(emby.id)
            for (changed in listOf(
                partial.copy(year = 2025),
                partial.copy(title = "Replacement"),
                movie.copy(externalIds = mapOf("tmdb" to "147", "imdb" to "tt2345678")),
                movie.copy(externalIds = mapOf("tmdb" to "148")),
            )) {
                val conflict = servers.match(emby, changed)
                assertEquals(MatchKind.CONFLICT, conflict.match)
                for (target in listOf(id, null)) {
                    assertEquals(ServerError.STALE, assertFailsWith<ServerFailure> {
                        servers.apply(emby.id, "films", listOf(ImportChoice(changed, target, conflict)))
                    }.reason)
                }
            }
            val samePage = listOf(movie.copy(year = 2025), movie.copy(id = "43"))
            assertEquals(MatchKind.CONFLICT, servers.preview(emby.id, samePage).first().match)
            assertEquals(before, servers.bindings(emby.id))
            val renamed = movie.copy(title = "Translated title", externalIds = mapOf("tmdb" to "147"))
            assertEquals(MatchKind.LINKED, servers.match(emby, renamed).match)
            assertEquals(MatchKind.EXTERNAL, servers.match(jelly, renamed).match)
            val separate = movie.copy(title = "Other film", year = 1993, externalIds = mapOf("tmdb" to "148"))
            assertEquals(MatchKind.NEW, servers.match(jelly, separate).match)
            servers.apply(jelly.id, "movies", listOf(ImportChoice(separate, null)))
            assertEquals(MatchKind.LINKED, servers.match(jelly, separate).match)
            assertEquals(MatchKind.CONFLICT, servers.match(emby, separate).match)
        }
    }

    @Test
    fun directBindingCheckComparesEveryReviewedFieldButAllowsNewRemoteState() = withDatabase { path ->
        path.useLibrary {
            servers.save(emby)
            servers.apply(emby.id, "all", listOf(ImportChoice(movie, null), ImportChoice(seriesItem, null)))
            val bindings = servers.bindings(emby.id)
            val film = bindings.single { it.ref.kind == MediaKind.MOVIE }
            val show = bindings.single { it.ref.kind == MediaKind.SERIES }
            servers.verifyBinding(film, movie.copy(favorite = false, played = false, positionTicks = 0))
            servers.verifyBinding(show, seriesItem)
            for (changed in listOf(
                film.copy(profileId = "other"), film.copy(viewId = "other"), film.copy(remoteId = "other"),
                film.copy(ref = show.ref), film.copy(ref = film.ref.copy(id = "other")),
                film.copy(title = "Edited"), film.copy(remoteTitle = "Different"),
                film.copy(localFavorite = true), film.copy(remoteFavorite = null),
                film.copy(localPlayed = true), film.copy(played = null), film.copy(positionTicks = null),
                film.copy(localRating = 0), film.copy(localPositionTicks = null),
            )) {
                assertEquals(ServerError.STALE, assertFailsWith<ServerFailure> {
                    servers.verifyBinding(changed, movie)
                }.reason)
            }
            movies.addWatch(film.ref.id, WatchDraft(null))
            assertFailsWith<ServerFailure> { servers.verifyBinding(film, movie) }
            servers.verifyBinding(film.copy(localPlayed = true), movie)
            servers.verifyBinding(show, seriesItem)
        }
    }

    @Test
    fun directIdentityCheckRejectsReusedIdsAndUsesOnlyThisAccountEvidence() = withDatabase { path ->
        path.useLibrary {
            servers.save(emby)
            servers.save(jelly)
            servers.apply(emby.id, "films", listOf(ImportChoice(movie, null)))
            val film = servers.bindings(emby.id).single()
            val alternate = movie.copy(externalIds = mapOf("tmdb" to "777"))
            servers.apply(jelly.id, "films", listOf(ImportChoice(alternate, film.ref.id)))
            servers.verifyBinding(servers.bindings(jelly.id).single(), alternate)
            servers.verifyBinding(film, movie)
            for (changed in listOf(
                alternate, seriesItem, movie.copy(id = "other"), movie.copy(year = 2010),
                movie.copy(title = "Unrelated", externalIds = emptyMap()),
                movie.copy(externalIds = mapOf("tmdb" to "147", "imdb" to "tt9999999")),
            )) {
                assertEquals(ServerError.STALE, assertFailsWith<ServerFailure> {
                    servers.verifyBinding(film, changed)
                }.reason)
            }
            servers.unlink(film)
            assertFailsWith<ServerFailure> { servers.verifyBinding(film, movie) }
        }
    }

    @Test
    fun movieResumeAndScoreCheckReviewedStateAndPreservePrivateHistory() = withDatabase { path ->
        val ticks = 1_799_999_999L
        val reviewed = path.useLibrary {
            servers.save(jelly)
            servers.apply(jelly.id, "films", listOf(ImportChoice(movie, null)))
            val initial = servers.bindings(jelly.id).single()
            assertEquals(0L, initial.localPositionTicks)
            assertNull(initial.localRating)
            assertFailsWith<IllegalArgumentException> { movies.setPosition(initial.ref.id, -1) }
            assertFailsWith<ServerFailure> { servers.commitPosition(initial, ticks, pull = false) }
            servers.commitPosition(initial, ticks, pull = true)
            assertFailsWith<ServerFailure> { servers.commitRating(initial, 17) }
            val pulled = initial.copy(positionTicks = ticks, localPositionTicks = ticks)
            assertFailsWith<ServerFailure> { servers.commitRating(pulled, 21) }
            servers.commitRating(pulled, 17)
            assertFailsWith<ServerFailure> { servers.commitPosition(pulled, 0, pull = true) }
            pulled.copy(localRating = 17)
        }
        path.useLibrary {
            assertEquals(reviewed, servers.bindings(jelly.id).single())
            val id = reviewed.ref.id
            movies.addWatch(id, WatchDraft(null, "Private"))
            val completed = movies.entries.first().single()
            assertEquals(0L, completed.positionTicks)
            assertEquals(17, completed.rating)
            movies.setPosition(id, 123)
            movies.editWatch(completed.watches.single().id, WatchDraft(null, "Corrected"))
            val resumed = reviewed.copy(localPlayed = true, localPositionTicks = 123)
            servers.commitPosition(resumed, 123, pull = false)
            assertEquals(resumed.copy(positionTicks = 123), servers.bindings(jelly.id).single())
            assertEquals("Corrected", movies.entries.first().single().watches.single().note)
        }
    }

    @Test
    fun seriesScoreKeepsPrivateDetailsAndRejectsMoviePosition() = withDatabase { path ->
        path.useLibrary {
            val show = boundShow()
            val draft = SeriesDraft("A show", 20, favorite = true, note = "Keep")
            series.editSeries(show.ref.id, draft)
            val reviewed = servers.bindings(jelly.id).single()
            assertNull(reviewed.localPositionTicks)
            assertEquals(20, reviewed.localRating)
            assertEquals(ServerError.UNSUPPORTED, assertFailsWith<ServerFailure> {
                servers.commitPosition(reviewed, 123, pull = true)
            }.reason)
            servers.commitRating(reviewed, 0)
            assertEquals(draft.copy(rating = 0), series.entries.first().single().details)
            assertEquals(reviewed.copy(localRating = 0), servers.bindings(jelly.id).single())
            assertFailsWith<ServerFailure> { servers.commitRating(reviewed, 12) }
        }
    }

    @Test
    fun episodePlaybackRequiresExactExistingStateAndNeverInventsOrReplacesHistory() = withDatabase { path ->
        path.useLibrary {
            val show = boundShow()
            assertTrue(servers.episodeStates(show).isEmpty())
            series.saveProgress(show.ref.id, 0, 1, 13)
            val unlinked = servers.episodeIdentities(show).single()
            assertFailsWith<ServerFailure> { servers.commitEpisode(show, unlinked, PlaybackField.PLAYED, 0) }
            assertFailsWith<ServerFailure> { servers.setEpisodeLink(show, unlinked, firstEpisode, true) }
            servers.setEpisodeLink(show, unlinked, firstEpisode.copy(season = 0), true)
            val original = servers.episodeIdentities(show).single()
            for (ticks in listOf(-1L, Long.MAX_VALUE)) {
                assertFailsWith<ServerFailure> { servers.commitEpisode(show, original, PlaybackField.POSITION, ticks) }
            }
            assertEquals(ServerError.UNSUPPORTED, assertFailsWith<ServerFailure> {
                servers.commitEpisode(show, original, PlaybackField.RATING, 0)
            }.reason)
            servers.commitEpisode(show, original, PlaybackField.POSITION, 1_799_999_999L)
            val resumed = original.copy(local = original.local.copy(progressMinutes = 2))
            assertEquals(resumed.local, servers.episodeStates(show).single())
            assertFailsWith<ServerFailure> { servers.commitEpisode(show, original, PlaybackField.PLAYED, 0) }
            servers.commitEpisode(show, resumed, PlaybackField.PLAYED, 0)
            assertEquals(resumed.local.copy(watched = true), servers.episodeStates(show).single())
            assertFailsWith<ServerFailure> { servers.commitEpisode(show, resumed, PlaybackField.POSITION, 0) }
            assertTrue(series.entries.first().single().seasons.single().episodes.single().watches.isEmpty())
            series.recordEpisode(show.ref.id, 0, 1, WatchDraft(null, "Keep"))
            val watched = servers.episodeIdentities(show).single()
            servers.commitEpisode(show, watched, PlaybackField.POSITION, 600_000_000)
            val episode = series.entries.first().single().seasons.single().episodes.single()
            assertEquals(1, episode.progressMinutes)
            assertEquals("Keep", episode.watches.single().note)
        }
    }

    @Test
    fun watchedLinksAreExplicitAccountScopedAndRemovedOnUnlink() = withDatabase { path ->
        val imported = firstEpisode.copy(played = false)
        val show = path.useLibrary {
            val binding = boundShow()
            series.saveProgress(binding.ref.id, 1, 2, 9)
            servers.addEpisodes(binding, listOf(imported))
            // The same remote identifier cannot silently acquire a second local target on a later page.
            assertFailsWith<ServerFailure> {
                servers.addEpisodes(binding, listOf(imported.copy(id = "new", number = 3), imported.copy(number = 4)))
            }
            assertEquals(2, servers.episodeStates(binding).size)
            servers.save(emby)
            servers.apply(emby.id, "shows", listOf(ImportChoice(seriesItem, binding.ref.id)))
            binding
        }
        path.useLibrary {
            val expected = WatchedLink(imported.id, imported.title, LocalEpisode(1, 1, false, 2))
            assertEquals(listOf(expected), servers.watchedLinks(show))
            val other = servers.bindings(emby.id).single()
            assertTrue(servers.watchedLinks(other).isEmpty())
            series.recordEpisode(show.ref.id, 1, 1, WatchDraft(null, "Private"))
            assertEquals(LocalEpisode(1, 1, true, 0), servers.watchedLinks(show).single().local)
            val before = series.entries.first()
            servers.unlink(show)
            assertFailsWith<ServerFailure> { servers.watchedLinks(show) }
            servers.apply(jelly.id, "shows", listOf(ImportChoice(seriesItem, show.ref.id)))
            assertTrue(servers.watchedLinks(servers.bindings(jelly.id).single()).isEmpty())
            assertEquals(before, series.entries.first())
        }
    }
}
