package app.momently.data

import app.momently.media.*
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import kotlin.test.*
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime

class BackupTest {
    private val date = LocalDate(2024, 2, 29)

    private fun withFolder(test: suspend (Path) -> Unit) = runBlocking {
        val folder = Files.createTempDirectory("momently-backup")
        try {
            test(folder)
        } finally {
            folder.toFile().deleteRecursively()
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

    @Test
    fun movieDetailsSurviveTrashAndRemainSearchableAfterRestore() = withFolder { folder ->
        val details = MovieInfo("Ebb Tide", date, "剧情", "潮汐", "Director", "Actor", "私人评价")
        val (ref, json) = folder.resolve("source.db").useLibrary {
            val id = movies.addMovie("岸", null, null, null, details = details)
            val ref = MediaRef(MediaKind.MOVIE, id)
            management.trash(setOf(ref))
            ref to backup.exportJson()
        }
        folder.resolve("target.db").useLibrary {
            assertFailsWith<IllegalArgumentException> { backup.preview(json.replace("2024-02-29", "2023-02-28")) }
            backup.restore(json)
            assertTrue(search("私人评价").first().isEmpty())
            management.restore(setOf(ref))
            assertEquals(details, movies.entries.first().single().details)
            for (term in listOf("ebb tide", "剧情", "潮汐", "Director", "Actor", "私人评价")) {
                assertEquals(ref.id, search(term).first().single().id)
            }
        }
    }

    @Test
    fun legacyFieldsStayOnTheOriginalDeviceAndCannotResurfaceFromAnArchive() = withFolder { folder ->
        val field = CustomField("渠道", "100%_Live")
        val (ref, json) = folder.resolve("source.db").useLibrary {
            val ref = MediaRef(MediaKind.MUSIC, music.addSong(SongDraft("Song", "Artist")))
            enrichment.saveCustomField(ref, field)
            val record = backup.exportJson()
            val artwork = backup.exportJson(true)
            for (payload in listOf(record, artwork, backup.exportSelection(setOf(ref), true))) {
                assertFalse("customFields" in payload || field.value in payload)
            }
            backup.applyMerged(record, record.replace("Song", "Updated"))
            assertEquals(listOf(field), enrichment.customFields(ref).first())
            ref to artwork
        }
        val legacy = json.dropLast(1) +
            ""","customFields":[{"kind":"MUSIC","mediaId":"${ref.id}","name":"渠道","value":"100%_Live"}]}"""
        folder.resolve("target.db").useLibrary {
            val review = backup.review(legacy)
            assertEquals(backup.preview(json), review.summary)
            review.confirm()
            assertEquals(json, backup.exportJson(true))
            assertTrue(enrichment.customFields(ref).first().isEmpty())
            assertTrue(search("渠道").first().isEmpty())
            management.trash(setOf(ref))
            management.restore(setOf(ref))
            assertTrue(search("%_").first().isEmpty())
            assertEquals(ref.id, search("Song").first().single().id)
        }
    }

    @Test
    fun appendsWholeEntriesReusesArtistsAndDoesNotReplaceTrashedOrEditedEntries() = withFolder { folder ->
        val (initial, updated) = folder.resolve("source.db").useLibrary {
            val movie = movies.addMovie("Old", 1998, null, WatchDraft(date))
            val initial = backup.exportJson()
            movies.editMovie(movie, "Changed", 1999)
            movies.addWatch(movie, WatchDraft(date))
            val game = games.saveGame(null, GameDraft("New"))
            enrichment.saveCustomField(MediaRef(MediaKind.GAME, game), CustomField("Store", "Arcade"))
            val show = series.addSeries(SeriesDraft("Series"))
            series.recordEpisode(show, 2, 1, WatchDraft(date))
            val song = music.addSong(SongDraft("B", "Dawn", "Sea", 2))
            music.logListen(song, date, "Outside")
            initial to backup.exportJson(includeArtwork = true)
        }
        folder.resolve("target.db").useLibrary {
            backup.restore(initial)
            val movie = MediaRef(MediaKind.MOVIE, movies.entries.first().single().id)
            management.trash(setOf(movie))
            music.addSong(SongDraft("A", "Dawn", "Sea", 1))
            val before = backup.exportJson()
            val plan = backup.review(updated)
            assertEquals(1, plan.skipped)
            assertEquals(BackupSummary(0, 1, 1, 1, 2, true), plan.summary)
            assertEquals(before, backup.exportJson())
            assertEquals(plan.summary, plan.confirm())
            assertTrue(movies.entries.first().isEmpty())
            assertTrue(search("Arcade").first().isEmpty())
            assertEquals("New", search("New").first().single().title)
            assertEquals(1, music.songs.first().map { it.albumId }.distinct().size)
            assertEquals(2, music.songs.first().size)
            val after = backup.exportJson()
            assertFailsWith<ImportChangedException> { plan.confirm() }
            val repeated = backup.review(updated)
            assertEquals(4, repeated.skipped)
            assertFalse(repeated.summary.canRestore)
            assertFailsWith<ImportChangedException> { repeated.confirm() }
            assertEquals(after, backup.exportJson())
            management.restore(setOf(movie))
            assertEquals("Old", movies.entries.first().single().title)
            assertEquals(1, movies.entries.first().single().watches.size)
        }
    }

    @Test
    fun collidingChildSkipsItsEntireParentAndStalePreviewCannotAppendAnything() = withFolder { folder ->
        val (original, changed) = folder.resolve("source.db").useLibrary {
            val id = series.addSeries(SeriesDraft("Series"))
            series.recordEpisode(id, 1, 1, WatchDraft(date))
            val original = backup.exportJson()
            movies.addMovie("New", null, null, null)
            original to backup.exportJson().replace(id, "alternate")
        }
        folder.resolve("target.db").useLibrary {
            backup.restore(original)
            val plan = backup.review(changed)
            assertEquals(1, plan.skipped)
            assertEquals(ImportConflict.CHILD, plan.entries.first().conflict)
            assertEquals(0, plan.summary.series)
            assertEquals(0, plan.summary.events)
            backup.review(changed).confirm()
            val after = backup.exportJson()
            assertFailsWith<ImportChangedException> { plan.confirm() }
            assertEquals(after, backup.exportJson())
            assertEquals(1, series.entries.first().size)
        }
    }

    @Test
    fun appendsGuestArtistsUsingExistingMusicIdentitiesAndKeepsDiscNumbers() = withFolder { folder ->
        val draft = SongDraft("Live", "Sol", "Concert", 4, genre = "Jazz", disc = 2, collaborators = listOf("Ava", "Kai"))
        val json = folder.resolve("source.db").useLibrary {
            music.addSong(draft)
            backup.exportJson()
        }
        folder.resolve("target.db").useLibrary {
            music.addSong(SongDraft("Other", "Kai"))
            val kai = music.songs.first().single().artistId
            assertFailsWith<IllegalArgumentException> { backup.review(json.replace("\"disc\":2", "\"disc\":0")) }
            assertFailsWith<IllegalArgumentException> { backup.review(json.replace("\"order\":1", "\"order\":3")) }
            backup.review(json).confirm()
            val song = music.songs.first().single { it.details.title == "Live" }
            assertEquals(draft, song.details)
            assertEquals(kai, song.collaboratorIds.last())
            assertEquals(song.id, search("Jazz").first().single().id)
            assertEquals(song.id, search("Ava").first().single().id)
            assertEquals(0, backup.review(json).summary.songs)
        }
    }

    @Test
    fun appendsEpisodeTitlesAndEmptySeasonEstimatesWithoutInventingWatches() = withFolder { folder ->
        val json = folder.resolve("source.db").useLibrary {
            val id = series.addSeries(SeriesDraft("海"))
            series.saveSeasonDetails(id, 1, 4)
            series.saveSeasonDetails(id, 2, 3)
            series.saveEpisodeDetails(id, 1, 3, "风暴", date)
            backup.exportJson()
        }
        folder.resolve("target.db").useLibrary {
            movies.addMovie("Unrelated", null, null, null)
            assertFailsWith<IllegalArgumentException> { backup.review(json.replace("2024-02-29", "2024-02-31")) }
            backup.review(json).confirm()
            val show = series.entries.first().single()
            assertEquals(7L, show.expectedCount)
            assertEquals(1, show.savedCount)
            assertEquals(0, show.watchedCount)
            assertEquals(date, show.seasons.flatMap { it.episodes }.single().airedOn)
            assertEquals(show.id, search("风暴").first().single().id)
            assertEquals(0, backup.review(json).summary.series)
        }
    }

    @Test
    fun gameLinksNeedBothNewEndpointsAndSurviveRestoringTrashedGames() = withFolder { folder ->
        val (base, extended, link) = folder.resolve("source.db").useLibrary {
            val parent = games.saveGame(null, GameDraft("Island"))
            val base = backup.exportJson()
            val dlc = games.saveGame(null, GameDraft("Island bonus"))
            val link = GameRelation(dlc, parent, GameRelationType.DLC_OF)
            games.addRelation(link)
            management.trash(setOf(MediaRef(MediaKind.GAME, parent)))
            Triple(base, backup.exportJson(), link)
        }
        folder.resolve("target.db").useLibrary {
            assertFailsWith<IllegalArgumentException> { backup.preview(extended.replace("DLC_OF", "UNKNOWN")) }
            assertFailsWith<IllegalArgumentException> {
                backup.preview(extended.replace("\"targetId\":\"" + link.targetId, "\"targetId\":\"" + link.sourceId))
            }
            backup.restore(extended)
            assertTrue(games.relations.first().isEmpty())
            management.restore(setOf(MediaRef(MediaKind.GAME, link.targetId)))
            assertEquals(listOf(link), games.relations.first())
        }
        folder.resolve("other.db").useLibrary {
            backup.restore(base)
            backup.review(extended).confirm()
            assertTrue(games.relations.first().isEmpty())
            assertEquals(2, games.games.first().size)
        }
    }

    @Test
    fun keepsTvMazeAttributionWithTheImportedEpisodeEvenWithoutTheCurrentShowLink() = withFolder { folder ->
        val origin = EpisodeOrigin(ProviderId.TVMAZE, "17861", "39140")
        val json = folder.resolve("source.db").useLibrary {
            val show = series.addSeries(SeriesDraft("Sea"))
            val ref = MediaRef(MediaKind.SERIES, show)
            enrichment.link(ref, MetadataCandidate(ProviderId.TVMAZE, origin.showId, "Sea", "", "en",
                "https://www.tvmaze.com/shows/17861"))
            val episode = CatalogEpisode(origin.externalId, 1, 1, "Pilot", date)
            val catalog = EpisodeCatalog(ProviderId.TVMAZE, origin.showId, listOf(episode), 0)
            series.appendEpisodes(show, catalog, setOf(origin.externalId))
            enrichment.unlink(ref, ProviderId.TVMAZE)
            backup.exportJson()
        }
        folder.resolve("target.db").useLibrary {
            movies.addMovie("Other", null, null, null)
            assertFailsWith<IllegalArgumentException> { backup.preview(json.replace("17861", "bad")) }
            backup.review(json).confirm()
            val episode = series.entries.first().single().seasons.single().episodes.single()
            assertEquals(origin, episode.origin)
            assertFalse(episode.watched)
        }
    }

    @Test
    fun otherReleasesShareOneRecordingAndReuseLocalCompilationIdentities() = withFolder { folder ->
        val json = folder.resolve("source.db").useLibrary {
            val song = music.addSong(SongDraft("First", "Band", "Live"))
            music.addRelease(song, "Various", "Collection", 2, 4)
            music.logListen(song, date, "")
            backup.exportJson()
        }
        folder.resolve("target.db").useLibrary {
            music.addSong(SongDraft("Other", "Various", "Collection"))
            val localAlbum = music.songs.first().single().albumId
            val review = backup.review(json)
            assertEquals(1, review.summary.events)
            review.confirm()
            val song = music.songs.first().single { it.details.title == "First" }
            assertEquals(localAlbum, song.releases.single().albumId)
            assertEquals(2, song.releases.single().disc)
            assertEquals(4, song.releases.single().track)
            assertEquals(1, song.listens.size)
            assertEquals(2, search("Collection").first().size)
            assertEquals(2, search("Various").first().size)
            assertEquals(0, backup.review(json).summary.songs)
        }
    }

    @Test
    fun partialArchivesIncludeOnlySelectedOwnersAndTheirDependencies() = withFolder { folder ->
        val (refs, json) = folder.resolve("source.db").useLibrary {
            val song = music.addSong(SongDraft("Chosen", "A", "One", collaborators = listOf("Guest")))
            music.addRelease(song, "Various", "Extra", 1, 2)
            val show = series.addSeries(SeriesDraft("Selected series"))
            series.saveEpisodeDetails(show, 1, 2, "Pilot", date)
            val first = games.saveGame(null, GameDraft("Port"))
            val second = games.saveGame(null, GameDraft("Excluded game"))
            games.addRelation(GameRelation(first, second, GameRelationType.OTHER_PLATFORM))
            music.addSong(SongDraft("Excluded song", "Excluded artist", "Excluded album"))
            val excluded = movies.addMovie("Excluded film", null, null, WatchDraft(date, "Excluded viewing"))
            val movie = MediaRef(MediaKind.MOVIE, excluded)
            enrichment.saveCustomField(movie, CustomField("Label", "Excluded data"))
            enrichment.link(movie, MetadataCandidate(ProviderId.WIKIDATA, "Q1", "Excluded metadata", "", "en",
                "https://www.wikidata.org/wiki/Q1"))
            val game = MediaRef(MediaKind.GAME, first)
            enrichment.link(game, assertNotNull(GamePage.Steam.resolve("123")))
            management.trash(setOf(game))
            val selected = setOf(game, MediaRef(MediaKind.SERIES, show), MediaRef(MediaKind.MUSIC, song))
            assertTrue(backup.exportEntries().any { it.ref == game && it.trashed })
            assertFailsWith<IllegalArgumentException> { backup.exportSelection(emptySet(), true) }
            assertFailsWith<IllegalStateException> { backup.exportSelection(setOf(game.copy(id = "missing")), true) }
            selected to backup.exportSelection(selected, true)
        }
        assertFalse("Excluded" in json)
        folder.resolve("target.db").useLibrary {
            val summary = backup.restore(json)
            assertEquals(1, summary.sources)
            assertEquals(refs, backup.exportEntries().map { it.ref }.toSet())
            assertEquals("Pilot", series.entries.first().single().seasons.single().episodes.single().title)
            assertEquals("Extra", music.songs.first().single().releases.single().album)
            assertEquals(listOf("Guest"), music.songs.first().single().details.collaborators)
            assertTrue(games.games.first().isEmpty())
            assertTrue(games.relations.first().isEmpty())
        }
    }

    @Test
    fun importingASubsetRequiresNewConfirmationAndRespectsConflictsAndTrash() = withFolder { folder ->
        val json = folder.resolve("source.db").useLibrary {
            movies.addMovie("Film", 2021, null, WatchDraft(date))
            val song = music.addSong(SongDraft("Song", "Artist", "Album"))
            music.addRelease(song, "Various", "Compilation", 1, 5)
            music.logListen(song, date, "Private")
            val game = games.saveGame(null, GameDraft("Game"))
            management.trash(setOf(MediaRef(MediaKind.GAME, game)))
            backup.exportJson()
        }
        folder.resolve("target.db").useLibrary {
            val original = backup.review(json)
            val song = original.entries.single { it.title == "Song" }.ref
            val select = checkNotNull(original.select)
            assertFailsWith<IllegalArgumentException> { select(emptySet()) }
            assertFailsWith<IllegalArgumentException> { select(setOf(song.copy(id = "unknown"))) }
            val first = select(setOf(song))
            assertEquals(BackupSummary(0, 0, 0, 1, 1, true), first.summary)
            assertTrue(backup.exportEntries().isEmpty())
            first.confirm()
            assertEquals("Compilation", music.songs.first().single().releases.single().album)
            assertFailsWith<ImportChangedException> { select(setOf(song)) }
            val append = backup.review(json)
            assertEquals(ImportConflict.ENTRY, append.entries.single { it.ref == song }.conflict)
            assertFailsWith<IllegalArgumentException> { checkNotNull(append.select)(setOf(song)) }
            val game = append.entries.single { it.trashed }
            val second = checkNotNull(append.select)(setOf(game.ref))
            assertEquals(0, second.skipped)
            assertEquals(0, second.summary.events)
            second.confirm()
            assertTrue(movies.entries.first().isEmpty())
            assertEquals(1, backup.exportEntries().count { it.trashed })
            assertFailsWith<ImportChangedException> { second.confirm() }
        }
    }

    private suspend fun MediaLibrary.seed(): String {
        val movie = movies.addMovie("远岸", 1984, 0, WatchDraft(null, "未知"))
        movies.setFavorite(movie, true)
        movies.addWatch(movie, WatchDraft(date, "line 1\n\"line 2\""))
        movies.setPosition(movie, 1_799_999_999L)
        val remembered = movies.addMovie("远岸", 2003, null, null)
        movies.setSeenWithoutHistory(remembered, true)
        val game = games.saveGame(null, GameDraft("Island", "PC", "Gold", GameStatus.PLAYING, 12, 19, true))
        games.logSession(game, date, 30)
        games.logSession(game, date, 20)
        val show = series.addSeries(SeriesDraft("群星", 13, true, "🪐"))
        series.recordEpisode(show, 0, 1, WatchDraft(null))
        series.recordEpisode(show, 1, 3, WatchDraft(date))
        series.saveProgress(show, 1, 3, 8)
        val song = music.addSong(SongDraft("Shore", "Dawn", "Sea", 1, 20, true, "Live"))
        music.addSong(SongDraft("Cloud", "Dawn", "Sea", 2))
        music.logListen(song, date, "Morning")
        music.logListen(song, date, "Evening")
        return backup.exportJson()
    }

    @Test
    fun snapshotBoundaryFollowsMidnightAtUtcPlusFourteenWithoutRelaxingNewEntries() {
        assertEquals(LocalDate(2024, 12, 31), latestBackupDate(Instant.parse("2024-12-31T09:59:59Z")))
        val now = Instant.parse("2024-12-31T10:00:00Z")
        val localDay = now.toLocalDateTime(TimeZone.of("-12:00")).date
        val remoteDay = LocalDate(2025, 1, 1)
        assertEquals(LocalDate(2024, 12, 30), localDay)
        assertEquals(remoteDay, latestBackupDate(now))
        assertFalse(isValidEventDate(remoteDay, localDay))
    }

    @Test
    fun snapshotAcceptsTheLatestPossibleCivilDayButRejectsImpossibleFutureDates() = withFolder { folder ->
        val json = folder.resolve("source.db").useLibrary { seed() }
        val latest = latestBackupDate(Clock.System.now())
        val portable = json.replace(date.toString(), latest.toString())
        // Leave a day of headroom if the boundary passes during the test.
        val future = json.replace(date.toString(), latest.plus(2, DateTimeUnit.DAY).toString())
        folder.resolve("target.db").useLibrary {
            assertFailsWith<IllegalArgumentException> { backup.preview(future) }
            assertFailsWith<IllegalArgumentException> { backup.restore(future) }
            assertTrue(backup.preview(portable).canRestore)
            backup.restore(portable)
            assertEquals(portable, backup.exportJson())
        }
    }

    @Test
    fun preservesIdentitiesRelationshipsAndOrderAcrossReopening() = withFolder { folder ->
        val json = folder.resolve("source.db").useLibrary { seed() }
        val destination = folder.resolve("destination.db")
        destination.useLibrary {
            val summary = BackupSummary(2, 1, 1, 2, 8, true)
            assertEquals(summary, backup.preview(json))
            assertTrue(movies.entries.first().isEmpty())
            assertEquals(summary, backup.restore(json))
        }
        destination.useLibrary {
            assertEquals(json, backup.exportJson())
            val remembered = movies.entries.first().first()
            assertTrue(remembered.seenWithoutHistory)
            assertTrue(remembered.watches.isEmpty())
            assertEquals(1_799_999_999L, movies.entries.first().last().positionTicks)
            assertEquals(62L, games.games.first().single().totalMinutes)
            val show = series.entries.first().single()
            assertEquals(1, show.watchedCount)
            assertEquals(8, show.seasons.last().episodes.single().progressMinutes)
            assertEquals(2, search("Dawn").first().size)
            assertEquals(listOf("Evening", "Morning"), music.songs.first().last().listens.map { it.note })
            assertFalse(backup.preview(json).canRestore)
        }
    }

    @Test
    fun invalidDocumentsAndChangesAfterPreviewNeverOverwriteLocalData() = withFolder { folder ->
        val json = folder.resolve("source.db").useLibrary { seed() }
        folder.resolve("target.db").useLibrary {
            for (bad in listOf(
                json.dropLast(1),
                json.replace("\"positionTicks\":1799999999", "\"positionTicks\":-1"),
                json.replace("\"seenWithoutHistory\":1", "\"seenWithoutHistory\":2"),
                json.replace("\"version\":1", "\"version\":42"),
                json.replace("\"minutes\":30", "\"minutes\":-1"),
                json.replace("\"movieId\":\"", "\"movieId\":\"missing-"),
                json.replace("2024-02-29", "2024-02-31"),
            )) {
                assertNotEquals(json, bad)
                assertFailsWith<IllegalArgumentException> { backup.preview(bad) }
                assertFailsWith<IllegalArgumentException> { backup.restore(bad) }
            }
            assertTrue(backup.preview(json).canRestore)
            music.addSong(SongDraft("Keep me", "A"))
            val before = backup.exportJson()
            assertFailsWith<LibraryNotEmptyException> { backup.restore(json) }
            assertEquals(before, backup.exportJson())
        }
    }

    @Test
    fun failedLastInsertRollsBackAllCollections() = withFolder { folder ->
        val json = folder.resolve("source.db").useLibrary { seed() }
        val target = folder.resolve("target.db")
        val empty = target.useLibrary { backup.exportJson() }
        DriverManager.getConnection("jdbc:sqlite:$target").use { db ->
            db.createStatement().use {
                it.execute("CREATE TRIGGER fail_listen BEFORE INSERT ON music_listen BEGIN SELECT RAISE(ABORT, 'test failure'); END")
            }
        }
        target.useLibrary {
            assertFailsWith<java.sql.SQLException> { backup.restore(json) }
        }
        target.useLibrary { assertEquals(empty, backup.exportJson()) }
    }
}
