package app.momently.data.providers

import app.momently.data.servers.*
import app.momently.media.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlin.test.*
import kotlinx.coroutines.test.runTest

class EpicSignInTest {
    @Test fun loginRequiresACompleteClientConfiguration() {
        assertFalse(epicClientConfigured(null, null))
        assertFalse(epicClientConfigured("client", ""))
        assertFalse(epicClientConfigured("client?", "configured"))
        assertFalse(epicClientConfigured("client", "secret\n"))
        assertTrue(epicClientConfigured("client", "configured"))
    }

    private val account = "a".repeat(32)
    private val headers = headersOf(HttpHeaders.ContentType, "application/json")
    private val token = """{"account_id":"$account","access_token":"example-token","expires_in":1200,
        "refresh_token":"do-not-store"}"""

    @Test fun browserGrantPagesAndCatalogStayBoundToEpic() = runTest {
        var seen = 0
        var saved: StoreSession? = null
        HttpClient(MockEngine { req ->
            val url = req.url
            assertEquals(URLProtocol.HTTPS, url.protocol)
            assertFalse("example-token" in url.toString() || "one-time" in url.toString() || "private" in url.toString())
            if (seen++ == 0) {
                assertEquals(HttpMethod.Post, req.method)
                assertEquals("api.epicgames.dev", url.host)
                assertEquals("/epic/oauth/v2/token", url.encodedPath)
                assertTrue(req.headers[HttpHeaders.Authorization]!!.startsWith("Basic "))
                val form = parseQueryString(req.body.toByteArray().decodeToString())
                assertEquals("one-time", form["code"])
                assertEquals(EPIC_CALLBACK, form["redirect_uri"])
                return@MockEngine respond(token, headers = headers)
            }
            assertEquals(HttpMethod.Get, req.method)
            assertEquals("Bearer example-token", req.headers[HttpHeaders.Authorization])
            if (url.host == "catalog-public-service-prod06.ol.epicgames.com") {
                assertEquals("/catalog/api/shared/namespace/test/bulk/items", url.encodedPath)
                assertEquals("id", url.parameters["id"])
                return@MockEngine respond("""{"id":{"title":"Library game"}}""", headers = headers)
            }
            assertEquals("library-service.live.use1a.on.epicgames.com", url.host)
            val json = when (url.encodedPath) {
                "/library/api/public/playtime/account/$account/all" -> """[{"artifactId":"app","totalTime":601}]"""
                "/library/api/public/items" -> if (url.parameters["cursor"] == null)
                    """{"records":[{"namespace":"test","catalogItemId":"id","appName":"app"}],
                        "responseMetadata":{"nextCursor":"next"}}"""
                else """{"records":[{"namespace":"test","catalogItemId":"d","appName":"dlc",
                    "metadata":{"title":"Extra","mainGameItem":{},"categories":[]}}],"responseMetadata":{}}"""
                else -> fail("Unexpected request")
            }
            respond(json, headers = headers)
        }) { followRedirects = false }.use { client ->
            val result = loginEpic(client, "operator", "private", { assertEquals("operator", it); "one-time" }) { saved = it }
            assertEquals(5, seen)
            assertEquals(1, result.skipped)
            assertEquals(StoreGame(GameStore.EPIC, account, "test:id", "Library game", 10), result.games.single())
            assertEquals("example-token", saved?.access)
            assertEquals(account, saved?.account)
            assertTrue(saved!!.expiresAt > kotlin.time.Clock.System.now().epochSeconds)
            assertFalse("example-token" in result.toString())
        }
    }

    @Test fun noGrantNoBrowserAndFailedReadsNeverSave() = runTest {
        var steps = 0
        HttpClient(MockEngine {
            if (steps++ == 0) respond(token, headers = headers)
            else respond("", HttpStatusCode.Forbidden)
        }) { followRedirects = false }.use { client ->
            assertFailsWith<StoreSignInUnavailableException> {
                loginEpic(client, null, null, { fail() }) { fail() }
            }
            assertEquals(0, steps)
            assertFailsWith<ProviderAccessException> {
                loginEpic(client, "operator", "private", { "code" }) { fail() }
            }
            assertEquals(2, steps)
        }
    }

    @Test fun rememberedEpicSessionNeedsNoBrowserOrClientSecretAndRevocationClearsOnlyEpic() = runTest {
        val store = object : VaultStore {
            val items = mutableMapOf<String, String>()
            override fun read(key: String) = items[key]
            override fun write(key: String, value: String) { items[key] = value }
            override fun delete(key: String) { items.remove(key) }
        }
        val vault = BoundVault { store }
        vault.saveStoreSession(GameStore.EPIC, StoreSession(account, "example-token", 4_000_000_000L))
        vault.saveSteamLogin("76561198000000001", "b".repeat(32))
        val service = OnlineMetadata(vault) {
            HttpClient(MockEngine {
                assertEquals(HttpMethod.Get, it.method)
                assertEquals("Bearer example-token", it.headers[HttpHeaders.Authorization])
                respond("", HttpStatusCode.Unauthorized)
            }) { followRedirects = false }
        }
        try {
            assertEquals(account, service.signedInAccount(GameStore.EPIC))
            assertFailsWith<StoreSessionExpiredException> { service.syncSignedIn(GameStore.EPIC) }
            assertNull(service.signedInAccount(GameStore.EPIC))
            assertEquals("76561198000000001", service.steamAccount())
        } finally { service.close() }
    }
}
