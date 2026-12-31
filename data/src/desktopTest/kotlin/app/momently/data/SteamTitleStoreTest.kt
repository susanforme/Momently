package app.momently.data

import app.momently.media.*
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class SteamTitleStoreTest {
    private val zh = SteamTitle("620", "zh-Hans", "传送门 2", "Q123")
    private val en = SteamTitle("620", "en", "Portal 2")
    private val page = checkNotNull(GamePage.Steam.resolve("620"))

    private fun database(test: suspend (Path) -> Unit) = runBlocking {
        val dir = Files.createTempDirectory("steam-titles")
        try {
            test(dir.resolve("library.db"))
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    private suspend fun Path.withLibrary(block: suspend MediaLibrary.() -> Unit) {
        val library = openMediaLibrary(this)
        try { library.block() } finally { library.close() }
    }

    @Test fun cacheSurvivesRestartAndDoesNotChangePersonalOrPortableData() = database { path ->
        path.withLibrary {
            enrichment.cacheSteamTitles(listOf(zh, en))
            assertEquals(listOf(en, zh), enrichment.cachedSteamTitles("620"))
            assertTrue(enrichment.steamTitles().first().isEmpty())
        }
        path.withLibrary {
            val game = GameDraft("My name", "PC", priorMinutes = 95, rating = 14, notes = "Private")
            val id = games.saveGame(null, game, page)
            val ref = MediaRef(MediaKind.GAME, id)
            assertEquals("620", enrichment.steamAppId(ref).first())
            assertNull(enrichment.steamAppId(ref.copy(kind = MediaKind.MOVIE)).first())
            assertEquals(mapOf(id to listOf(en, zh)), enrichment.steamTitles().first())
            val revised = zh.copy(name = "传送门2", wikiId = null)
            enrichment.cacheSteamTitles(listOf(revised))
            assertEquals(listOf(en, revised), enrichment.cachedSteamTitles("620"))
            assertEquals(game, games.games.first().single().details)
            assertEquals(listOf(page), enrichment.links(ref).first())
            val json = backup.exportJson(includeArtwork = true)
            assertFalse("传送门" in json || en.name in json || "Q123" in json)
        }
    }

    @Test fun globalSearchRefreshesAliasesWithoutReplacingThePersonalTitle() = database { path ->
        path.withLibrary {
            val id = games.saveGame(null, GameDraft("My name"), page)
            assertTrue(search("传送门").first().isEmpty())
            enrichment.cacheSteamTitles(listOf(zh, en))
            assertEquals(id, search("传送门").first().single().id)
            assertEquals("My name", search("portal").first().single().title)
            enrichment.unlink(MediaRef(MediaKind.GAME, id), ProviderId.STEAM)
            assertTrue(search("传送门").first().isEmpty())
        }
    }

    @Test fun holdingFallbackDoesNotLeakThroughConflictsOrTrash() = database { path ->
        path.withLibrary {
            val item = StoreGame(GameStore.STEAM, "local", "620", "Portal 2")
            val id = games.confirmStoreGames(games.previewStoreGames(listOf(item))).single()
            val ref = MediaRef(MediaKind.GAME, id)
            val appId = enrichment.steamAppId(ref)
            val titles = enrichment.steamTitles()
            enrichment.cacheSteamTitles(listOf(zh))
            assertEquals(mapOf(id to listOf(zh)), titles.first())
            enrichment.unlink(ref, ProviderId.STEAM)
            assertEquals("620", appId.first())
            assertEquals(mapOf(id to listOf(zh)), titles.first())
            enrichment.link(ref, checkNotNull(GamePage.Steam.resolve("400")))
            assertNull(appId.first())
            assertTrue(titles.first().isEmpty())
            enrichment.link(ref, page)
            assertEquals("620", appId.first())
            management.trash(setOf(ref))
            assertNull(appId.first())
            assertTrue(titles.first().isEmpty())
            management.restore(setOf(ref))
            assertEquals(mapOf(id to listOf(zh)), titles.first())
        }
    }

    @Test fun expiredNamesAreUnavailableEvenWhenTheGameRemainsLinked() = database { path ->
        path.withLibrary {
            games.saveGame(null, GameDraft("Local"), page)
            enrichment.cacheSteamTitles(listOf(zh, en))
            DriverManager.getConnection("jdbc:sqlite:$path").use { db ->
                db.createStatement().use { it.execute("UPDATE steam_title_cache SET expires_at = 1") }
            }
            assertTrue(enrichment.cachedSteamTitles("620").isEmpty())
            assertTrue(enrichment.steamTitles().first().isEmpty())
        }
        path.withLibrary {
            val id = games.games.first().single().id
            assertEquals("620", enrichment.steamAppId(MediaRef(MediaKind.GAME, id)).first())
            assertTrue(enrichment.cachedSteamTitles("620").isEmpty())
        }
    }

    @Test fun onlyCanonicalIdentifiersLocalesAndDisplayNamesAreCacheable() {
        assertFailsWith<IllegalArgumentException> { zh.copy(appId = "0620") }
        assertFailsWith<IllegalArgumentException> { zh.copy(appId = "4294967296") }
        assertFailsWith<IllegalArgumentException> { zh.copy(wikiId = "Q0") }
        assertFailsWith<IllegalArgumentException> { zh.copy(language = "zh-Hant") }
        assertFailsWith<IllegalArgumentException> { en.copy(name = " \n ") }
    }
}
