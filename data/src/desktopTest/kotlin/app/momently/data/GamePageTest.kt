package app.momently.data

import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class GamePageTest {
    @Test
    fun onlyAcceptsCanonicalPublicReferences() {
        val steam = GamePage.Steam
        assertEquals(steam.resolve("42"), steam.resolve("https://store.steampowered.com/app/42/Some_Title/"))
        assertEquals("42", steam.resolve("42")?.externalId)
        assertEquals("https://www.igdb.com/games/one-two", GamePage.Igdb.resolve("one-two")?.sourceUrl)
        assertEquals("123", GamePage.SteamGridDb.resolve("https://www.steamgriddb.com/game/123")?.externalId)
        listOf("0", "+2", "004", "4294967296", "42/../43", "42?token", "42#link",
            "https://store.steampowered.com@invalid/app/42", "https://store.steampowered.com/app/42/name?query",
            "https://store.steampowered.com/app/42/name/extra").forEach { assertNull(steam.resolve(it)) }
        assertNull(GamePage.Igdb.resolve("https://www.igdb.com/games/../login"))
    }

    @Test
    fun linksStayScopedToTheirGameAndRoundTripWithPublicSources() = runBlocking {
        val dir = Files.createTempDirectory("game-references")
        val source = openMediaLibrary(dir.resolve("source.db"))
        val target = openMediaLibrary(dir.resolve("destination.db"))
        try {
            val game = MediaRef(MediaKind.GAME, source.games.saveGame(null, GameDraft("Voyage")))
            val film = MediaRef(MediaKind.MOVIE, source.movies.addMovie("Voyage", null, null, null))
            val steam = assertNotNull(GamePage.Steam.resolve("78236"))
            val igdb = assertNotNull(GamePage.Igdb.resolve("indie-voyage"))
            assertFailsWith<IllegalArgumentException> { source.enrichment.link(film, steam) }
            assertFailsWith<IllegalArgumentException> { source.enrichment.link(game, steam.copy(sourceUrl = "https://invalid.invalid")) }
            source.enrichment.link(game, steam)
            source.enrichment.link(game, igdb)
            val json = source.backup.exportJson(includeArtwork = true)
            assertFailsWith<IllegalArgumentException> { target.backup.review(json.replace("store.steampowered.com", "invalid.invalid")) }
            target.backup.restore(json)
            assertEquals(setOf(steam, igdb), target.enrichment.links(game).first().toSet())
            assertEquals(game.id, target.search("78236").first().single().id)
            assertEquals(game.id, target.search("indie-voyage").first().single().id)
            target.enrichment.unlink(game, ProviderId.STEAM)
            assertTrue(target.search("78236").first().isEmpty())
            assertEquals(igdb, target.enrichment.links(game).first().single())
        } finally {
            source.close()
            target.close()
            dir.toFile().deleteRecursively()
        }
    }
}
