package app.momently.data

import app.momently.media.GameDraft
import app.momently.media.GameRelation
import app.momently.media.GameRelationType
import app.momently.media.MediaKind
import app.momently.media.MediaRef
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

class GameRelationsTest {
    @Test
    fun linksAreUniqueAcrossDirectionsAndNeverMergeOrEraseGameProgress() = runBlocking {
        val dir = Files.createTempDirectory("momently-related-games")
        val path = dir.resolve("library.db")
        var library = openMediaLibrary(path)
        try {
            val base = library.games.saveGame(null, GameDraft("River", "PC", favorite = true, priorMinutes = 37))
            library.games.logSession(base, LocalDate(2024, 1, 2), 4, "Session")
            assertFailsWith<IllegalArgumentException> { GameRelation(base, base, GameRelationType.DLC_OF) }
            assertFailsWith<IllegalStateException> {
                library.games.addRelation(GameRelation("missing", base, GameRelationType.OTHER_PLATFORM))
            }
            val links = GameRelationType.entries.map { type ->
                val other = library.games.saveGame(null, GameDraft("River", "Console", type.name))
                val link = GameRelation(other, base, type)
                library.games.addRelation(link)
                assertFailsWith<IllegalStateException> { library.games.addRelation(link) }
                assertFailsWith<IllegalStateException> {
                    library.games.addRelation(GameRelation(base, other, GameRelationType.REMAKE_OF))
                }
                link
            }
            val snapshot = library.games.games.first()
            val first = links.first()
            val game = setOf(MediaRef(MediaKind.GAME, first.sourceId))
            val baseGame = setOf(MediaRef(MediaKind.GAME, base))
            assertFailsWith<IllegalStateException> {
                library.games.removeRelation(first.copy(type = GameRelationType.EDITION_OF))
            }
            library.management.trash(game)
            assertEquals(links.drop(1).toSet(), library.games.relations.first().toSet())
            assertFailsWith<IllegalStateException> { library.games.removeRelation(first) }
            assertFailsWith<IllegalStateException> {
                library.games.addRelation(GameRelation(first.sourceId, links.last().sourceId, GameRelationType.DLC_OF))
            }
            library.management.trash(baseGame)
            library.close()
            library = openMediaLibrary(path)
            library.management.restore(game)
            assertTrue(library.games.relations.first().isEmpty())
            library.management.restore(baseGame)
            assertEquals(links.toSet(), library.games.relations.first().toSet())
            links.forEach { library.games.removeRelation(it) }
            assertTrue(library.games.relations.first().isEmpty())
            assertEquals(snapshot, library.games.games.first())
        } finally {
            library.close()
            dir.toFile().deleteRecursively()
        }
    }
}
