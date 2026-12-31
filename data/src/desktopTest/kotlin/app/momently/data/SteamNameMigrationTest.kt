package app.momently.data

import app.momently.media.*
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class SteamNameMigrationTest {
    @Test fun upgradesOnlyStoreNamesWithoutChangingTheGameOrItsLinks() = runBlocking {
        val root = Files.createTempDirectory("steam-v43")
        val path = root.resolve("library.db")
        try {
            val page = checkNotNull(GamePage.Steam.resolve("620"))
            val old = openMediaLibrary(path)
            val id = try {
                old.games.saveGame(null, GameDraft("Portal 2"), page)
            } finally { old.close() }
            DriverManager.getConnection("jdbc:sqlite:$path").use { db ->
                db.createStatement().use { sql ->
                    sql.execute("DROP TABLE steam_game_title")
                    sql.execute("ALTER TABLE game_entry DROP COLUMN custom_title")
                    sql.execute("CREATE TABLE steam_title_cache(app_id TEXT, language TEXT, name TEXT, wiki_id TEXT, expires_at INTEGER)")
                    sql.execute("INSERT INTO steam_title_cache VALUES ('620','en','Portal 2',NULL,1), ('620','zh-Hans','旧别名','Q42',9999999999999)")
                    sql.execute("PRAGMA user_version = 43")
                }
            }
            val current = openMediaLibrary(path)
            try {
                assertEquals(listOf(SteamTitle("620", "en", "Portal 2")), current.enrichment.savedSteamTitles("620"))
                assertEquals(GameDraft("Portal 2"), current.games.games.first().single().details)
                assertEquals(listOf(page), current.enrichment.links(MediaRef(MediaKind.GAME, id)).first())
                assertTrue(current.search("旧别名").first().isEmpty())
            } finally { current.close() }
        } finally { root.toFile().deleteRecursively() }
    }
}
