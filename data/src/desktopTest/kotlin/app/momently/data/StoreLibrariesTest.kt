package app.momently.data

import app.momently.data.providers.*
import app.momently.data.servers.*
import app.momently.media.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class StoreLibrariesTest {
    private val account = "76561198000000001"
    private val key = "e".repeat(32)
    private val response = """{"response":{"game_count":3,"games":[
        {"appid":1,"name":"One","playtime_forever":720,"img_icon_url":"${"b".repeat(40)}"},
        {"appid":2,"name":"Two"},{"appid":3,"name":"Three","playtime_forever":0}]}}"""

    @Test fun refreshUsesBoundSecretAndNeverStoresUnverifiedReplacements() = runTest {
        val store = object : VaultStore {
            val entries = mutableMapOf<String,String>()
            override fun read(key: String) = entries[key]
            override fun write(key: String, value: String) { entries[key] = value }
            override fun delete(key: String) { entries.remove(key) }
        }
        val vault = BoundVault { store }
        var calls = 0
        val service = OnlineMetadata(vault) {
            HttpClient(MockEngine { request ->
                calls++
                assertEquals("api.steampowered.com", request.url.host)
                assertEquals("/IPlayerService/GetOwnedGames/v1/", request.url.encodedPath)
                assertEquals(account, request.url.parameters["steamid"])
                assertEquals("true", request.url.parameters["include_appinfo"])
                assertEquals(if (calls == 2) "english" else "schinese", request.url.parameters["language"])
                assertFalse(key in request.url.toString())
                if (request.headers["x-webapi-key"] == key)
                    respond(response, headers = headersOf(HttpHeaders.ContentType, "application/json"))
                else respond("Denied", HttpStatusCode.Forbidden)
            })
        }
        try {
            val batch = service.steamGames(account, key, true, "zh-CN")
            assertEquals(listOf(720L, null, 0L), batch.games.map { it.minutes })
            assertTrue(batch.games.first().iconUrl!!.endsWith(".jpg"))
            assertEquals(account, service.steamAccount())
            assertFailsWith<ProviderAccessException> { service.steamGames(account, "a".repeat(32), true) }
            assertEquals(batch, service.steamGames(account, "", false, "zh"))
            assertFailsWith<ProviderAccessException> { service.steamGames("76561198000000002", "", false) }
            service.forgetSteam()
            assertNull(service.steamAccount())
            assertEquals(3, calls)
        } finally { service.close() }
    }

    @Test fun vanityUrlsResolveOnlyThroughSteamAndBindTheCanonicalId() = runTest {
        val paths = mutableListOf<String>()
        HttpClient(MockEngine { request ->
            paths += request.url.encodedPath
            assertEquals("api.steampowered.com", request.url.host)
            assertFalse(key in request.url.toString())
            val body = if ("ResolveVanityURL" in request.url.encodedPath) {
                assertNull(request.url.parameters["language"])
                assertEquals("demo", request.url.parameters["vanityurl"])
                """{"response":{"success":1,"steamid":"$account"}}"""
            } else response
            respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }).use { http ->
            val source = SteamLibrary(http, null)
            assertFailsWith<ProviderAccessException> {
                source.load("https://steamcommunity.com.other.example/id/demo", key, false)
            }
            assertTrue(paths.isEmpty())
            val batch = source.load("https://steamcommunity.com/id/demo/", key, false)
            assertEquals(listOf(account), batch.games.map { it.accountId }.distinct())
            assertEquals(listOf("/ISteamUser/ResolveVanityURL/v1/", "/IPlayerService/GetOwnedGames/v1/"), paths)
        }
    }

    @Test fun privateAndInvalidAreNotZeroTime() {
        fun parse(text: String) = parseStoreFile(GameStore.STEAM, account, text)
        assertFailsWith<StoreHiddenException> { parse("""{"response":{}}""") }
        assertTrue(parse("""{"response":{"game_count":0}}""").games.isEmpty())
        assertEquals(parse(response), parseStoreFile(GameStore.STEAM, "https://steamcommunity.com/profiles/$account/", response))
        assertFailsWith<ProviderAccessException> { parseStoreFile(GameStore.STEAM, "", response) }
        assertEquals(1, parse("""{"response":{"games":[{"appid":5,"playtime_forever":-1}]}}""").skipped)
        val file = parseStoreFile(GameStore.STEAM, "", """
            "AppState"
            {
                "appid"  "440"
                "name"   "Test"
                "LastOwner" "Private"
            }
        """).games.single()
        assertEquals(StoreGame(GameStore.STEAM, "local", "440", "Test"), file)
    }

    @Test fun installedAndOwnedEpicShareIdentityWithoutInventingTimeOrReadingSessionData() {
        val item = """{"CatalogNamespace":"demo","CatalogItemId":"id","DisplayName":"Test","AppName":"X"}"""
        val library = """[{"metadata":{"namespace":"demo","id":"id"},"app_name":"X","app_title":"Test",
            "dlcs":[{}],"playtime_forever":222},{}]"""
        val installed = parseStoreFile(GameStore.EPIC, "one", item)
        val owned = parseStoreFile(GameStore.EPIC, "one", library)
        assertEquals(installed.games, owned.games)
        assertEquals(StoreGame(GameStore.EPIC,"one","demo:id","Test"), owned.games.single())
        assertEquals(1, owned.skipped)
        assertFailsWith<IllegalArgumentException> { parseStoreFile(GameStore.EPIC, "", """{"AppName":"X"}""") }
    }
}
