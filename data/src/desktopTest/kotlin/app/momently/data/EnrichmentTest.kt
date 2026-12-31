package app.momently.data

import app.momently.media.*
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class EnrichmentTest {
    private val wiki = MetadataCandidate(
        ProviderId.WIKIDATA, "Q42", "External title", "Description", "en", "https://www.wikidata.org/wiki/Q42",
    )
    private val maze = MetadataCandidate(
        ProviderId.TVMAZE, "42", "Show", "", "en", "https://www.tvmaze.com/shows/42", "https://example.org/show.jpg",
    )
    private val remote = Artwork(ArtworkSource.URL, "https://example.org/cover.jpg", 240, 320, byteArrayOf(1, 2, 3))
    private val file = Artwork(ArtworkSource.FILE, null, 800, 600, ByteArray(1_200_017) { (it / 17).toByte() })

    private fun withDatabase(block: suspend (Path) -> Unit) = runBlocking {
        val folder = Files.createTempDirectory("momently-enrichment")
        try {
            block(folder.resolve("library.db"))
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
    fun translationsFollowOneExternalIdentityAndSurvivePortableExport() = withDatabase { path ->
        val translated = wiki.copy(title = "远岸", description = "译文", language = "zh")
        val (ref, json) = path.useLibrary {
            val ref = MediaRef(MediaKind.MOVIE, movies.addMovie("Local", 2020, null, null, wiki))
            enrichment.link(ref, translated)
            enrichment.link(ref, translated.copy(description = "更新"))
            assertEquals(2, enrichment.links(ref).first().size)
            assertEquals("Local", search("远岸").first().single().title)
            assertEquals(ref.id, search("External title").first().single().id)
            ref to backup.exportJson(includeArtwork = true)
        }
        path.resolveSibling("import.db").useLibrary {
            val duplicate = json.replace("\"language\":\"zh\"", "\"language\":\"en\"")
            assertFailsWith<IllegalArgumentException> { backup.review(duplicate) }
            backup.restore(json)
            assertEquals(listOf(wiki, translated.copy(description = "更新")), enrichment.links(ref).first())
            enrichment.link(ref, wiki.copy(externalId = "Q43", sourceUrl = "https://www.wikidata.org/wiki/Q43"))
            assertEquals("Q43", enrichment.links(ref).first().single().externalId)
            assertTrue(search("远岸").first().isEmpty())
            assertEquals("Local", movies.entries.first().single().title)
        }
    }

    @Test
    fun linksAreScopedByKindEditionAndProviderWithoutChangingPersonalData() = withDatabase { path ->
        val game = path.useLibrary {
            val game = MediaRef(MediaKind.GAME, games.saveGame(null, GameDraft("My name", "PC", notes = "Private")))
            val other = MediaRef(MediaKind.GAME, games.saveGame(null, GameDraft("My name", "Switch")))
            val movie = MediaRef(MediaKind.MOVIE, movies.addMovie("My title", null, 15, WatchDraft(null, "Private")))
            val before = games.games.first()
            for (ref in listOf(game, other, movie)) enrichment.link(ref, wiki)
            assertFailsWith<IllegalArgumentException> { enrichment.link(game.copy(kind = MediaKind.MOVIE), wiki) }
            enrichment.unlink(other, wiki.provider)
            assertTrue(enrichment.links(other).first().isEmpty())
            assertEquals(listOf(wiki), enrichment.links(movie).first())
            assertEquals(before, games.games.first())
            game
        }
        path.useLibrary {
            assertEquals(listOf(wiki), enrichment.links(game).first())
            assertEquals("Private", movies.entries.first().single().watches.single().note)
        }
    }

    @Test
    fun changingTvmazeDiscardsOnlyItsOwnCoverAndRejectsStaleDownloads() = withDatabase { path ->
        path.useLibrary {
            val ref = MediaRef(MediaKind.SERIES, series.addSeries(SeriesDraft("Local show", 17, true)))
            val cover = remote.copy(source = ArtworkSource.TVMAZE, url = maze.imageUrl)
            enrichment.link(ref, wiki)
            enrichment.link(ref, maze)
            enrichment.setArtwork(ref, cover)
            enrichment.link(ref, maze.copy(description = "Updated"))
            assertContentEquals(cover.bytes, enrichment.artwork(ref).first()?.bytes)
            enrichment.link(ref, maze.copy(imageUrl = "https://example.org/new.jpg"))
            assertNull(enrichment.artwork(ref).first())
            assertFailsWith<IllegalArgumentException> { enrichment.setArtwork(ref, cover) }
            enrichment.link(ref, maze)
            enrichment.setArtwork(ref, cover)
            enrichment.unlink(ref, ProviderId.TVMAZE)
            assertNull(enrichment.artwork(ref).first())
            assertEquals(listOf(wiki), enrichment.links(ref).first())
            enrichment.setArtwork(ref, file)
            enrichment.link(ref, maze)
            enrichment.unlink(ref, ProviderId.TVMAZE)
            assertContentEquals(file.bytes, enrichment.artwork(ref).first()?.bytes)
        }
    }

    @Test
    fun clearCacheRetainsRemoteReferencesAndImportedFilesAcrossReopen() = withDatabase { path ->
        val (song, movie) = path.useLibrary {
            val song = MediaRef(MediaKind.MUSIC, music.addSong(SongDraft("Song", "Artist")))
            val movie = MediaRef(MediaKind.MOVIE, movies.addMovie("Movie", null, null, null))
            enrichment.setArtwork(song, file)
            enrichment.setArtwork(movie, remote)
            enrichment.clearCache()
            song to movie
        }
        path.useLibrary {
            assertEquals(remote.copy(bytes = null), enrichment.artwork(movie).first())
            assertContentEquals(file.bytes, enrichment.artwork(song).first()?.bytes)
            enrichment.removeArtwork(song)
            assertNull(enrichment.artwork(song).first())
        }
    }

    @Test
    fun exceeding32MiBRetainsAllSavedDownloadsUntilManualCleanup() = withDatabase { path ->
        path.useLibrary {
            val refs = List(7) { MediaRef(MediaKind.MOVIE, movies.addMovie("Movie $it", null, null, null)) }
            val large = remote.copy(bytes = ByteArray(MAX_ARTWORK_BYTES) { it.toByte() })
            refs.take(6).forEach { enrichment.setArtwork(it, large) }
            assertContentEquals(large.bytes, enrichment.artwork(refs[0]).first()?.bytes)
            enrichment.setArtwork(refs.last(), large)
            assertContentEquals(large.bytes, enrichment.artwork(refs[1]).first()?.bytes)
            assertContentEquals(large.bytes, enrichment.artwork(refs[0]).first()?.bytes)
            assertContentEquals(large.bytes, enrichment.artwork(refs.last()).first()?.bytes)
            enrichment.clearCache()
            for (ref in refs) assertEquals(remote.copy(bytes = null), enrichment.artwork(ref).first())
        }
    }

    @Test
    fun failedMetadataWriteRollsBackCoverReplacement() = withDatabase { path ->
        val ref = path.useLibrary {
            val ref = MediaRef(MediaKind.MOVIE, movies.addMovie("Movie", null, null, null))
            enrichment.setArtwork(ref, file)
            ref
        }
        DriverManager.getConnection("jdbc:sqlite:$path").use { db ->
            db.createStatement().use {
                it.execute("CREATE TRIGGER fail_write BEFORE INSERT ON artwork BEGIN SELECT RAISE(ABORT, 'test'); END")
            }
        }
        path.useLibrary {
            assertFailsWith<java.sql.SQLException> { enrichment.setArtwork(ref, remote) }
            assertContentEquals(file.bytes, enrichment.artwork(ref).first()?.bytes)
        }
    }

    @Test
    fun thumbnailsSurviveRestartRegenerateAndNeverReplaceTheImportedOriginal() = withDatabase { path ->
        val preview = java.io.ByteArrayOutputStream().apply {
            javax.imageio.ImageIO.write(java.awt.image.BufferedImage(6, 8, 1), "png", this)
        }.toByteArray()
        val originals = path.resolveSibling("library.db.originals").toFile()
        val thumbs = path.resolveSibling("library.db.cache/thumbs-480-v1").toFile()
        val ref = path.useLibrary {
            val ref = MediaRef(MediaKind.MOVIE, movies.addMovie("Poster", null, null, null))
            enrichment.setArtwork(ref, file)
            assertContentEquals(file.bytes, originals.listFiles()!!.single().readBytes())
            assertContentEquals(preview, enrichment.thumbnail(ref) { preview }.first()?.bytes)
            assertContentEquals(preview, thumbs.listFiles()!!.single().readBytes())
            ref
        }
        path.useLibrary {
            assertContentEquals(preview, enrichment.thumbnail(ref) { error("Unexpected render") }.first()?.bytes)
            thumbs.deleteRecursively()
            assertContentEquals(preview, enrichment.thumbnail(ref) {
                assertContentEquals(file.bytes, it.bytes)
                preview
            }.first()?.bytes)
            enrichment.clearCache()
            assertTrue(thumbs.listFiles().isNullOrEmpty())
            assertContentEquals(file.bytes, originals.listFiles()!!.single().readBytes())
            enrichment.setArtwork(ref, remote)
            assertTrue(originals.listFiles()!!.none { it.isFile })
            assertContentEquals(preview, enrichment.thumbnail(ref) { preview }.first()?.bytes)
            enrichment.clearCache()
            assertNull(enrichment.thumbnail(ref) { error("Cannot render evicted cover") }.first())
            assertTrue(thumbs.listFiles().isNullOrEmpty())
            assertEquals(remote.url, enrichment.artwork(ref).first()?.url)
        }
    }

    @Test
    fun failedFileWriteKeepsThePriorSelection() = withDatabase { path ->
        path.useLibrary {
            val ref = MediaRef(MediaKind.MOVIE, movies.addMovie("Test", null, null, null))
            enrichment.setArtwork(ref, file)
            Files.writeString(path.resolveSibling("library.db.originals/saved-images"), "Not a directory")
            assertFailsWith<java.io.IOException> { enrichment.setArtwork(ref, remote) }
            assertContentEquals(file.bytes, enrichment.artwork(ref).first()?.bytes)
        }
    }

    @Test
    fun portableBackupRestoresOriginalsAndLinksWithoutNetworkOrCacheBytes() = withDatabase { path ->
        val bytes = java.io.ByteArrayOutputStream().apply {
            javax.imageio.ImageIO.write(java.awt.image.BufferedImage(20, 34, 1), "png", this)
        }.toByteArray()
        val (movie, game, json) = path.useLibrary {
            val movie = MediaRef(MediaKind.MOVIE, movies.addMovie("Title", null, null, null))
            val game = MediaRef(MediaKind.GAME, games.saveGame(null, GameDraft("Game")))
            enrichment.setArtwork(movie, inspectArtwork(bytes))
            enrichment.link(game, wiki)
            enrichment.setArtwork(game, remote)
            val records = backup.exportJson()
            assertTrue("Q42" in records)
            assertFalse(wiki.sourceUrl in records)
            Triple(movie, game, backup.exportJson(includeArtwork = true))
        }
        val destination = path.resolveSibling("restored.db")
        destination.useLibrary {
            val preview = backup.preview(json)
            assertEquals(1, preview.originals)
            assertEquals(1, preview.sources)
            assertFailsWith<IllegalArgumentException> { backup.restore(json.replace("www.wikidata.org", "evil.example")) }
            assertFailsWith<IllegalArgumentException> { backup.restore(json.replace("cover.jpg", "cover.jpg?token=secret")) }
            assertTrue(backup.preview(json).canRestore)
            assertFalse(Files.exists(path.resolveSibling("restored.db.originals")))
            backup.restore(json)
        }
        destination.useLibrary {
            assertContentEquals(bytes, enrichment.artwork(movie).first()?.bytes)
            assertEquals(remote.copy(bytes = null), enrichment.artwork(game).first())
            assertEquals(wiki, enrichment.links(game).first().single())
            assertEquals(json, backup.exportJson(includeArtwork = true))
        }
    }

    @Test
    fun selectiveArchiveIgnoresUnavailableOriginalsOutsideTheBatch() = withDatabase { path ->
        val bytes = java.io.ByteArrayOutputStream().apply {
            javax.imageio.ImageIO.write(java.awt.image.BufferedImage(20, 34, 1), "png", this)
        }.toByteArray()
        val (selected, json) = path.useLibrary {
            val other = MediaRef(MediaKind.MOVIE, movies.addMovie("Private", null, null, null))
            enrichment.link(other, wiki)
            enrichment.setArtwork(other, inspectArtwork(bytes))
            assertTrue(path.resolveSibling("library.db.originals").toFile().listFiles()!!.single().delete())
            val selected = MediaRef(MediaKind.MOVIE, movies.addMovie("Public", null, null, null))
            enrichment.setArtwork(selected, inspectArtwork(bytes))
            assertFailsWith<OriginalUnavailableException> { backup.exportJson(true) }
            selected to backup.exportSelection(setOf(selected), true)
        }
        assertFalse("Private" in json || "Q42" in json)
        path.resolveSibling("target.db").useLibrary {
            assertEquals(1, backup.restore(json).originals)
            assertContentEquals(bytes, enrichment.artwork(selected).first()?.bytes)
            assertEquals(json, backup.exportJson(true))
        }
    }

    @Test
    fun reportsActualBytesAndIgnoresFilesReclaimedByTheSystem() = withDatabase { path ->
        path.useLibrary {
            val ref = MediaRef(MediaKind.MOVIE, movies.addMovie("Local", null, null, null))
            val bytes = java.io.ByteArrayOutputStream().apply {
                javax.imageio.ImageIO.write(java.awt.image.BufferedImage(16, 17, 1), "png", this)
            }.toByteArray()
            assertEquals(ArtworkUsage(0, 0, 0), enrichment.artworkUsage())
            enrichment.setArtwork(ref, file)
            enrichment.setArtwork(ref, remote, ArtworkRole.BACKDROP)
            enrichment.thumbnail(ref) { bytes }.first()
            assertEquals(ArtworkUsage(1_200_017, 3, bytes.size.toLong()), enrichment.artworkUsage())
            path.resolveSibling("library.db.cache").toFile().deleteRecursively()
            assertEquals(3L, enrichment.artworkUsage().downloads)
            path.resolveSibling("library.db.originals/saved-images").toFile().deleteRecursively()
            assertEquals(0L, enrichment.artworkUsage().downloads)
            enrichment.clearCache()
            assertEquals(ArtworkUsage(1_200_017, 0, 0), enrichment.artworkUsage())
        }
    }

    @Test
    fun upgradesChunkedOriginalsWithoutRetainingDownloadedBytes() = withDatabase { path ->
        val ref = path.useLibrary {
            MediaRef(MediaKind.MOVIE, movies.addMovie("Old cover", null, null, null))
        }
        DriverManager.getConnection("jdbc:sqlite:$path").use { db ->
            db.createStatement().use { s ->
                // Recreate the legacy image tables on this disposable v16 fixture.
                s.execute("DROP TABLE screenshot_thumbnail")
                s.execute("DROP TABLE screenshot_link")
                s.execute("DROP TABLE screenshot_asset")
                s.execute("DROP TABLE IF EXISTS journal_game_alias")
                s.execute("ALTER TABLE metadata_link DROP COLUMN screen_info")
                s.execute("ALTER TABLE metadata_link DROP COLUMN screen_expires")
                s.execute("DROP TABLE original_integrity")
                s.execute("DROP TABLE thumbnail_cache")
                s.execute("DROP TABLE artwork_cache")
                s.execute("DROP TABLE pending_original")
                s.execute("DROP TABLE artwork")
                s.execute("CREATE TABLE artwork(media_kind TEXT, media_id TEXT, art_source TEXT, url TEXT, width INTEGER, height INTEGER)")
                s.execute("CREATE TABLE artwork_chunk(media_kind TEXT, media_id TEXT, chunk_no INTEGER, payload BLOB)")
                s.execute("CREATE TABLE artwork_cache(access_sequence INTEGER, media_kind TEXT, media_id TEXT, byte_count INTEGER)")
                s.execute("INSERT INTO artwork VALUES ('MOVIE', '${ref.id}', 'FILE', NULL, 800, 600)")
                s.execute("INSERT INTO artwork_chunk VALUES ('MOVIE', '${ref.id}', 1, X'0304')")
                s.execute("INSERT INTO artwork_chunk VALUES ('MOVIE', '${ref.id}', 0, X'0102')")
                s.execute("DROP TABLE steam_game_title")
                for (column in listOf("custom_title", "ownership", "device", "completed_on", "started_on", "release_date", "genre", "publisher", "developer")) {
                    s.execute("ALTER TABLE game_entry DROP COLUMN $column")
                }
                s.execute("ALTER TABLE game_session DROP COLUMN started_at")
                s.execute("ALTER TABLE game_session DROP COLUMN note")
                s.execute("PRAGMA user_version = 16")
            }
        }
        repeat(2) {
            path.useLibrary {
                enrichment.clearCache()
                assertTrue(screenshots.list().first().isEmpty())
                assertContentEquals(byteArrayOf(1, 2, 3, 4), enrichment.artwork(ref).first()?.bytes)
                assertEquals(4L, enrichment.artworkUsage().originals)
            }
        }
    }
    private val film = MetadataCandidate(
        ProviderId.TMDB, "42", "Selected title", "Remote synopsis", "en-US",
        "https://www.themoviedb.org/movie/42", "https://image.tmdb.org/t/p/w342/film.jpg",
        ScreenInfo(original = "Title", scoreTenths = 83, votes = 74, complete = true),
    )

    @Test
    fun screenSnapshotsAndPostersAreScopedExpiringAndExcludedFromBackups() = withDatabase { db ->
        val show = film.copy(sourceUrl = "https://www.themoviedb.org/tv/42")
        val poster = remote.copy(source = ArtworkSource.TMDB, url = film.imageUrl)
        val (movie, series) = db.useLibrary {
            val movie = MediaRef(MediaKind.MOVIE, movies.addMovie("My movie", 2014, 15, null, film))
            val series = MediaRef(MediaKind.SERIES, this.series.addSeries(SeriesDraft("My show", 9), show))
            enrichment.setArtwork(movie, poster)
            assertFailsWith<AlreadyLinked> { movies.addMovie("Other", null, null, null, film) }
            assertFailsWith<IllegalArgumentException> { this.series.addSeries(SeriesDraft("Wrong"), film) }
            val exported = backup.exportJson(includeArtwork = true)
            assertFalse("Remote synopsis" in exported || "tmdb.org" in exported)
            assertTrue("TMDB" in exported)
            assertEquals(2, backup.preview(exported).sources)
            movie to series
        }
        db.useLibrary {
            assertEquals(film, enrichment.links(movie).first().single())
            assertEquals(show, enrichment.links(series).first().single())
            assertContentEquals(poster.bytes, enrichment.artwork(movie).first()?.bytes)
            assertEquals(15, movies.entries.first().single().rating)
            assertEquals(9, this.series.entries.first().single().details.rating)
            enrichment.setArtwork(series, file)
            assertFailsWith<IllegalStateException> { enrichment.setArtwork(series, poster) }
            enrichment.link(series, show.copy(description = "Updated"))
            assertEquals("Updated", enrichment.links(series).first().single().description)
        }
        DriverManager.getConnection("jdbc:sqlite:$db").use { connection ->
            connection.createStatement().use { it.execute("UPDATE metadata_link SET screen_expires = 1 WHERE media_kind='MOVIE'") }
        }
        db.useLibrary {
            assertTrue(enrichment.links(movie).first().isEmpty())
            assertContentEquals(poster.bytes, enrichment.artwork(movie).first()?.bytes)
            assertEquals(1, enrichment.links(series).first().size)
            assertEquals("42", enrichment.identities(movie).first()[ProviderId.TMDB])
            assertFailsWith<AlreadyLinked> { movies.addMovie("Renamed", null, null, null, film) }
            enrichment.clearTmdb()
            assertTrue(enrichment.workIdentities().isEmpty())
            assertNull(enrichment.artwork(movie).first())
            assertTrue(enrichment.links(series).first().isEmpty())
            assertEquals(ArtworkSource.FILE, enrichment.artwork(series).first()?.source)
            assertEquals("My movie", movies.entries.first().single().title)
            assertEquals("My show", this.series.entries.first().single().details.title)
        }
    }
}
