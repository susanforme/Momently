package app.momently.data.vault

import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

class JournalCatalogTest {
    private val day = LocalDate(2024, 1, 1)

    private fun devices(test: suspend (MediaLibrary, MediaLibrary, VaultSettings) -> Unit) = runBlocking {
        val root = Files.createTempDirectory("journal-catalog")
        val a = openMediaLibrary(root.resolve("a.db"))
        val b = openMediaLibrary(root.resolve("b.db"))
        try {
            test(a, b, VaultSettings(location = root.resolve("shared").toString(), encrypted = false))
        } finally {
            a.close()
            b.close()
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
    fun independentNamesakesRetainTheirOwnAlbumEditionsAndListeningEvents() = devices { a, b, settings ->
        val ids = listOf(a, b).map { db ->
            val person = db.music.saveArtist(null, ArtistDraft("Artist"))
            val album = db.music.saveAlbum(null, AlbumDraft("Same", person))
            val event = db.music.saveAlbumListen(album, null, day, "First")
            Triple(person, album, event)
        }
        a.sync(settings)
        b.sync(settings)
        a.sync(settings)
        for (db in listOf(a, b)) {
            assertEquals(ids.map { it.first }.toSet(), db.music.artists.first().map { it.id }.toSet())
            assertEquals(ids.toSet(), db.music.albums.first().map { Triple(it.artistId, it.id, it.listens.single().id) }.toSet())
            assertTrue(db.review(settings).changes.isEmpty())
        }
        val (person, album) = ids.first()
        a.music.saveArtist(person, ArtistDraft("Renamed"))
        a.music.saveAlbum(album, AlbumDraft("Live", person, rating = 17))
        b.music.saveArtist(person, ArtistDraft("Artist", aliases = listOf("Stage")))
        b.music.saveAlbum(album, AlbumDraft("Same", person, rating = 14, review = "Other"))
        a.music.saveAlbumListen(album, null, day, "Again")
        b.music.saveAlbumListen(album, null, day, "Again")
        a.sync(settings)
        val review = b.review(settings)
        assertEquals("rating", review.conflicts.single().field)
        review.confirm(setOf(review.conflicts.single().key))
        a.sync(settings)
        for (db in listOf(a, b)) {
            val saved = db.music.albums.first().single { it.id == album }
            assertEquals("Renamed", saved.artist)
            assertEquals(listOf("Stage"), db.music.artists.first().single { it.id == person }.aliases)
            assertEquals("Live", saved.title)
            assertEquals("Other", saved.review)
            assertEquals(17, saved.rating)
            assertEquals(3, saved.listens.map { it.id }.distinct().size)
            assertTrue(db.review(settings).changes.isEmpty())
        }
    }

    @Test
    fun firstProfileRenameKeepsEarlierIdentityAndTrashConflictsWithNewListening() = devices { a, b, settings ->
        a.music.addSong(SongDraft("Track", "Artist", "Release"))
        val person = a.music.artists.first().single().id
        val album = a.music.albums.first().single().id
        a.sync(settings)
        b.sync(settings)
        a.music.saveArtist(person, ArtistDraft("New artist"))
        a.music.saveAlbum(album, AlbumDraft("New release", person))
        a.sync(settings)
        b.sync(settings)
        assertEquals(person, b.music.artists.first().single().id)
        assertEquals(album, b.music.albums.first().single().id)
        assertEquals("New release", b.music.songs.first().single().details.album)
        a.music.setAlbumTrashed(album, true)
        b.music.saveAlbumListen(album, null, day, "Recent")
        a.sync(settings)
        val review = b.review(settings)
        assertEquals("trashedAt", review.conflicts.single().field)
        review.confirm(emptySet())
        a.sync(settings)
        for (db in listOf(a, b)) {
            val saved = db.music.albums.first().single()
            assertFalse(saved.trashed)
            assertEquals("Recent", saved.listens.single().note)
            assertTrue(db.review(settings).changes.isEmpty())
        }
    }

    @Test
    fun independentMovieCutsKeepSeparateViewingHistoryAndLocalOnlyPaths() = devices { a, b, settings ->
        val movie = a.movies.addMovie("Film", null, null, null)
        a.sync(settings)
        b.sync(settings)
        val left = a.movies.saveEdition(movie, null, EditionDraft("Cut", 110, "/private/a.mov"))
        val right = b.movies.saveEdition(movie, null, EditionDraft("Cut", 117, "/private/b.mov"))
        a.movies.addEditionWatch(movie, left, WatchDraft(day, "A"))
        b.movies.addEditionWatch(movie, right, WatchDraft(day, "B"))
        a.sync(settings)
        val preview = b.review(settings)
        assertTrue(preview.changes.any { it.field == "movieEditions" && it.local == "Cut (2)" })
        preview.confirm(emptySet())
        a.sync(settings)
        for ((db, mine) in listOf(a to left, b to right)) {
            val saved = db.movies.entries.first().single()
            assertEquals(setOf("Cut", "Cut (2)"), saved.editions.map { it.details.name }.toSet())
            assertEquals(mine, saved.editions.single { it.details.fileRef != null }.id)
            assertEquals(mapOf("A" to left, "B" to right), saved.watches.associate { it.note to it.editionId })
            assertFalse("/private/" in db.backup.exportJson())
            assertTrue(db.review(settings).changes.isEmpty())
        }
    }

    @Test
    fun storeSnapshotsCountOncePerAccountAndNeverSumTheSameLifetimeTotal() = devices { a, b, settings ->
        suspend fun MediaLibrary.importStore(vararg items: StoreGame) {
            games.confirmStoreGames(games.previewStoreGames(items.toList()))
        }
        val shared = StoreGame(GameStore.STEAM, "shared", "620", "Puzzle", 100)
        a.importStore(shared, shared.copy(accountId = "one", minutes = 20))
        b.importStore(shared, shared.copy(accountId = "two", minutes = 30))
        a.sync(settings)
        b.sync(settings)
        a.sync(settings)
        for (db in listOf(a, b)) {
            val saved = db.games.games.first().single()
            assertEquals(150L, saved.totalMinutes)
            assertEquals(3, saved.holdings.size)
            assertTrue(db.review(settings).changes.isEmpty())
        }
        a.importStore(shared.copy(minutes = 130))
        b.importStore(shared.copy(minutes = 120))
        a.sync(settings)
        b.sync(settings)
        a.sync(settings)
        for (db in listOf(a, b)) {
            assertEquals(180L, db.games.games.first().single().storeMinutes)
            assertTrue(db.review(settings).changes.isEmpty())
        }
    }
}
