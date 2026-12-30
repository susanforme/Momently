package app.momently.data

import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate

class PlatformSearchTest {
    @Test fun inlineSummaryFollowsReviewedGroupsAndExcludesPrivateDetails() = runTest {
        val directory = Files.createTempDirectory("platform-search")
        val library = openMediaLibrary(directory.resolve("search.db"))
        try {
            val games = library.games
            val steam = StoreGame(GameStore.STEAM, "76561198000000001", "42", "Valley", 720)
            val first = games.confirmStoreGames(games.previewStoreGames(listOf(steam))).single()
            val second = games.saveGame(null, GameDraft("Valley", "Nintendo Switch", priorMinutes = 300))
            games.logSession(first, LocalDate(2025, 4, 1), 60, "private session")
            suspend fun hits() = library.search("Valley").first()
            assertEquals(720L, hits().single { it.id == first }.play?.minutes)
            games.addRelation(GameRelation(first, second, GameRelationType.OTHER_PLATFORM))
            assertEquals(2, hits().size)
            assertTrue(hits().all { it.play == GameSearchSummary(listOf("Nintendo Switch", "Steam"), 1020L) })
            assertTrue(library.search(steam.accountId).first().isEmpty())
            assertTrue(library.search("private session").first().isEmpty())
            library.management.trash(setOf(MediaRef(MediaKind.GAME, second)))
            assertEquals(GameSearchSummary(listOf("Steam"), 720L), hits().single().play)
        } finally {
            library.close()
            directory.toFile().deleteRecursively()
        }
    }
}
