package app.momently.data

import app.momently.media.*
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

class MergedBackupTest {
    private val date = LocalDate(2024, 2, 29)

    private fun withDatabases(run: suspend (Path, Path) -> Unit) = runBlocking {
        val folder = Files.createTempDirectory("momently-merge")
        try {
            run(folder.resolve("local.db"), folder.resolve("other.db"))
        } finally {
            folder.toFile().deleteRecursively()
        }
    }

    private suspend fun <T> Path.library(block: suspend MediaLibrary.() -> T): T {
        val db = openMediaLibrary(this)
        return try {
            db.block()
        } finally {
            db.close()
        }
    }

    @Test
    fun reviewedMovieAndGameChangesPreserveLocalOnlyAssociations() = withDatabases { local, other ->
        val profile = ServerProfile("e", ServerKind.EMBY, "Home", "https://example.org/emby", "s", "u", "Ada")
        val remote = RemoteItem("42", MediaKind.MOVIE, "Film", 2002, played = true)
        val link = MetadataCandidate(ProviderId.WIKIDATA, "Q42", "Film", "", "en", "https://www.wikidata.org/wiki/Q42")
        val original = ByteArrayOutputStream().apply {
            ImageIO.write(BufferedImage(12, 16, BufferedImage.TYPE_INT_RGB), "png", this)
        }.toByteArray()
        val (ref, baseline) = local.library {
            servers.save(profile)
            servers.apply(profile.id, "films", listOf(ImportChoice(remote, null)))
            val ref = servers.bindings(profile.id).single().ref
            movies.addWatch(ref.id, WatchDraft(date, "First"))
            val game = games.saveGame(null, GameDraft("Sky"))
            games.logSession(game, date, 30)
            enrichment.link(ref, link)
            ref to backup.exportJson()
        }
        val merged = other.library {
            backup.restore(baseline)
            movies.setRating(ref.id, 19)
            movies.editMovie(ref.id, "Film", 2002, MovieInfo(review = "Review"))
            movies.editWatch(movies.entries.first().single().watches.single().id, WatchDraft(null, "Edited"))
            movies.addWatch(ref.id, WatchDraft(date, "Again"))
            val game = games.games.first().single()
            games.editSession(game.sessions.single().id, date, 20, "Corrected")
            games.logSession(game.id, date, 35, "Second")
            games.saveGame(null, GameDraft("New entry"))
            backup.exportJson()
        }
        local.library {
            // Public IDs are part of the reviewed journal. Artwork and cached descriptions are local.
            enrichment.unlink(ref, ProviderId.WIKIDATA)
            assertFailsWith<ImportChangedException> { backup.applyMerged(baseline, merged) }
            enrichment.link(ref, link)
            enrichment.setArtwork(ref, Artwork(ArtworkSource.FILE, null, 12, 16, original))
            assertEquals(baseline, backup.exportJson())
            backup.applyMerged(baseline, merged)
            assertEquals(merged, backup.exportJson())
        }
        local.library {
            assertEquals(merged, backup.exportJson())
            assertEquals(merged, (backup as SqlLibraryBackup).exportVersion(false))
            val binding = servers.bindings(profile.id).single()
            assertEquals(ref, binding.ref)
            assertEquals(remote.id, binding.remoteId)
            assertEquals(19, binding.localRating)
            assertEquals(listOf(link), enrichment.links(ref).first())
            assertContentEquals(original, enrichment.artwork(ref).first()?.bytes)
            assertEquals(2, movies.entries.first().single().watches.size)
            assertEquals(55L, games.games.first().single { it.details.title == "Sky" }.totalMinutes)
            assertEquals(backup.exportJson(true), backup.exportJson(true))
        }
    }

    @Test
    fun mergesRelationshipsCreditsTrashAndRestorationsWithoutReorderingHistory() = withDatabases { local, other ->
        val baseline = local.library {
            val seriesId = series.addSeries(SeriesDraft("Spring"))
            series.recordEpisode(seriesId, 1, 1, WatchDraft(date))
            val songId = music.addSong(SongDraft("Night", "One", "Debut", 1, collaborators = listOf("Two", "Three")))
            music.addRelease(songId, "Various", "Compilation")
            music.logListen(songId, date, "First")
            val gameId = games.saveGame(null, GameDraft("Game"))
            val editionId = games.saveGame(null, GameDraft("Port"))
            games.addRelation(GameRelation(editionId, gameId, GameRelationType.OTHER_PLATFORM))
            val ref = MediaRef(MediaKind.GAME, gameId)
            management.addTag(setOf(ref), "Old")
            enrichment.saveCustomField(ref, CustomField("Shop", "A"))
            backup.exportJson()
        }
        val (trashed, restored) = other.library {
            backup.restore(baseline)
            val show = series.entries.first().single()
            series.editSeries(show.id, SeriesDraft("Renamed", 14))
            series.editEpisodeWatch(show.seasons.single().episodes.single().watches.single().id, WatchDraft(date, "Again"))
            series.saveProgress(show.id, 1, 1, 17)
            series.saveSeasonDetails(show.id, 1, 10)
            series.saveEpisodeDetails(show.id, 1, 1, "Pilot", date)
            series.recordEpisode(show.id, 1, 2, WatchDraft(date))
            val song = music.songs.first().single()
            music.removeRelease(song.id, song.releases.single())
            music.editSong(song.id, SongDraft("Dawn", "New artist", "Deluxe", 3, genre = "Jazz", disc = 2,
                collaborators = listOf("Three", "Two")))
            music.addRelease(song.id, "One", "Debut")
            val listen = song.listens.single().id
            music.editListen(listen, date, "Edited")
            val songRef = MediaRef(MediaKind.MUSIC, song.id)
            management.trashEvent(songRef, listen)
            val relation = games.relations.first().single()
            games.removeRelation(relation)
            games.addRelation(relation.copy(type = GameRelationType.EDITION_OF))
            games.saveGame(relation.targetId, GameDraft("Game", "PC", favorite = true))
            val ref = MediaRef(MediaKind.GAME, relation.targetId)
            management.removeTag(setOf(ref), "Old")
            management.addTag(setOf(ref), "New")
            enrichment.saveCustomField(ref, CustomField("Shop", "B"))
            management.trash(setOf(ref))
            val trashed = backup.exportJson()
            management.restore(setOf(ref))
            management.restoreEvent(songRef, listen)
            trashed to backup.exportJson()
        }
        local.library {
            backup.applyMerged(baseline, trashed)
            assertEquals(trashed, backup.exportJson())
            assertEquals("Edited", management.trashedEvents.first().single().note)
            assertTrue(games.relations.first().isEmpty())
            backup.applyMerged(trashed, restored)
        }
        local.library {
            assertEquals(restored, backup.exportJson())
            assertEquals(GameRelationType.EDITION_OF, games.relations.first().single().type)
            assertEquals(17, series.entries.first().single().seasons.single().episodes.first().progressMinutes)
        }
    }

    @Test
    fun staleBaselineUnsupportedPayloadAndLostOrMovedEventsFailAtomically() = withDatabases { local, _ ->
        local.library {
            val first = movies.addMovie("First", null, null, null)
            val second = movies.addMovie("Second", null, null, null)
            val beforeWatch = backup.exportJson()
            movies.addWatch(first, WatchDraft(date))
            val baseline = backup.exportJson()
            assertFailsWith<ImportChangedException> { backup.applyMerged(beforeWatch, baseline) }
            assertFailsWith<ImportChangedException> { backup.applyMerged("$baseline ", baseline) }
            assertFailsWith<IllegalArgumentException> { backup.applyMerged(baseline, backup.exportJson(true)) }
            assertFailsWith<IllegalArgumentException> { backup.applyMerged(baseline, beforeWatch) }
            // This would change the first movie before rejecting a later event reassignment.
            val changed = baseline.replace("First", "Changed").replace("\"movieId\":\"$first\"", "\"movieId\":\"$second\"")
            assertFailsWith<IllegalArgumentException> { backup.applyMerged(baseline, changed) }
            assertEquals(baseline, backup.exportJson())
            movies.setRating(first, 11)
            assertFailsWith<ImportChangedException> { backup.applyMerged(baseline, baseline) }
            assertEquals(11, movies.entries.first().single { it.id == first }.rating)
        }
    }
}
