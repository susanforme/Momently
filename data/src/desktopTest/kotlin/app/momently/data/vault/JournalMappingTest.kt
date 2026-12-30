package app.momently.data.vault

import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class JournalMappingTest {
    private val broadcast = EpisodeCandidate(
        EpisodeMappingKey("TVMAZE", "501", EpisodeOrder.BROADCAST, "321"), 1, 1,
        EpisodeFacts("Part 1", "Original"),
    )
    private val dvd = broadcast.copy(key = broadcast.key.copy(order = EpisodeOrder.DVD))

    private suspend fun MediaLibrary.review(settings: VaultSettings) = checkNotNull(backup.vault).sync(settings)

    private suspend fun MediaLibrary.sync(settings: VaultSettings) {
        val review = review(settings)
        assertTrue(review.conflicts.isEmpty(), review.conflicts.map { it.field }.toString())
        review.confirm(emptySet())
    }

    private fun devices(test: suspend (MediaLibrary, MediaLibrary, MediaLibrary, VaultSettings) -> Unit) = runBlocking {
        val folder = Files.createTempDirectory("journal-map")
        val a = openMediaLibrary(folder.resolve("a.db"))
        val b = openMediaLibrary(folder.resolve("b.db"))
        val restored = openMediaLibrary(folder.resolve("restored.db"))
        try {
            test(a, b, restored, VaultSettings(location = folder.resolve("shared").toString(), encrypted = false))
        } finally {
            a.close()
            b.close()
            restored.close()
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun splitMappingsRestoreAndMergeAcrossIndependentLocalEpisodeIds() = devices { a, b, copy, settings ->
        val show = a.series.addSeries(SeriesDraft("Show"))
        a.sync(settings)
        b.sync(settings)
        suspend fun makeEpisodes(db: MediaLibrary): List<String> {
            db.series.recordEpisode(show, 1, 1, WatchDraft(null, "First"))
            db.series.recordEpisode(show, 1, 2, WatchDraft(null, "Second"))
            return db.series.entries.first().single().seasons.single().episodes.sortedBy { it.number }.map { it.id }
        }
        val left = makeEpisodes(a)
        val right = makeEpisodes(b)
        assertNotEquals(left, right)
        val first = checkNotNull(a.series.mappings)
        val second = checkNotNull(b.series.mappings)
        first.apply(show, broadcast, left.toSet(), null)
        second.apply(show, dvd, setOf(right.last()), null)
        a.sync(settings)
        b.sync(settings)
        a.sync(settings)
        for ((db, ids) in listOf(a to left, b to right)) {
            val mapped = checkNotNull(db.series.mappings).observe(show).first().associate { it.candidate to it.localEpisodeIds }
            assertEquals(mapOf(broadcast to ids.toSet(), dvd to setOf(ids.last())), mapped)
            assertTrue(db.review(settings).changes.isEmpty())
        }
        val json = b.backup.exportSelection(setOf(MediaRef(MediaKind.SERIES, show)), false)
        copy.backup.restore(json)
        assertEquals(second.observe(show).first().toSet(), checkNotNull(copy.series.mappings).observe(show).first().toSet())

        val oldA = first.observe(show).first().single { it.candidate == broadcast }
        val oldB = second.observe(show).first().single { it.candidate == broadcast }
        first.apply(show, broadcast, emptySet(), oldA)
        second.apply(show, broadcast, setOf(right.first()), oldB)
        a.sync(settings)
        val review = b.review(settings)
        val conflict = review.conflicts.single()
        assertEquals("episodeMappings", conflict.field)
        assertNull(conflict.remote)
        assertTrue(conflict.local.orEmpty().contains("TVMAZE"))
        assertEquals(2, second.observe(show).first().size)
        review.confirm(setOf(conflict.key))
        assertEquals(dvd, second.observe(show).first().single().candidate)
        assertEquals(4, b.series.entries.first().single().seasons.single().episodes.sumOf { it.watches.size })
        assertTrue(b.review(settings).changes.isEmpty())
    }

    @Test
    fun onlyTheSelectedFactCarriesAttributionAndIndependentFactsAreKept() = devices { a, b, copy, settings ->
        val game = a.games.saveGame(null, GameDraft("Puzzle"))
        a.sync(settings)
        b.sync(settings)
        val left = CatalogGame(CatalogIdentity(GameCatalog.RAWG, "1"), "Puzzle",
            developer = "Studio", publisher = "Publisher")
        val right = CatalogGame(CatalogIdentity(GameCatalog.MOBY, "2"), "Puzzle",
            developer = "Other studio", genre = "Adventure")
        checkNotNull(a.games.catalog).fill(a.games.games.first().single(), left, setOf(GameFact.DEVELOPER, GameFact.PUBLISHER))
        checkNotNull(b.games.catalog).fill(b.games.games.first().single(), right, setOf(GameFact.DEVELOPER, GameFact.GENRE))
        a.sync(settings)
        val review = b.review(settings)
        assertEquals("developer", review.conflicts.single().field)
        review.confirm(setOf(review.conflicts.single().key))
        a.sync(settings)
        copy.backup.restore(b.backup.exportJson())
        for (db in listOf(a, b, copy)) {
            val facts = checkNotNull(db.games.catalog).origins(game).first().associate { it.field to it.identity }
            assertEquals(mapOf(
                GameFact.DEVELOPER to left.identity, GameFact.PUBLISHER to left.identity, GameFact.GENRE to right.identity,
            ), facts)
            assertEquals("Studio", db.games.games.first().single().details.developer)
            assertTrue(db.review(settings).changes.isEmpty())
        }
    }
}
