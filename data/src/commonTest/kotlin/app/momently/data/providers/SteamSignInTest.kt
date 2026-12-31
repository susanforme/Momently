package app.momently.data.providers

import app.momently.media.*
import app.momently.data.servers.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.*
import kotlin.io.encoding.Base64
import kotlin.test.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*

class SteamSignInTest {
    private val account = "76561198000000001"
    private val access = "fixture." + Base64.UrlSafe.encode("""{"sub":"$account","exp":4000000000}""".encodeToByteArray())
        .trimEnd('=') + ".fixture"
    private val first = "https://s.team/q/1/101"
    private val second = "https://s.team/q/1/202"
    private val begin = """{"response":{"client_id":"101","request_id":"ZmFrZS1zaWduLWlu",
        "interval":5,"challenge_url":"$first"}}"""
    private val approved = """{"response":{"access_token":"$access","refresh_token":"never-use-this"}}"""
    private val json = headersOf(HttpHeaders.ContentType, "application/json; charset=UTF-8")

    private fun mock(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) =
        HttpClient(MockEngine) {
            followRedirects = false
            engine { addHandler(handler) }
        }

    @Test fun rotatesChallengeAndUsesTheApprovedAccountOnlyOnce() = runTest {
        val displayed = mutableListOf<String>()
        var step = 0
        mock { req ->
            assertEquals("api.steampowered.com", req.url.host)
            assertEquals(URLProtocol.HTTPS, req.url.protocol)
            assertNull(req.headers[HttpHeaders.Cookie])
            assertNull(req.headers["x-webapi-key"])
            assertNull(req.url.parameters["key"])
            assertFalse("never-use-this" in req.url.toString())
            if (req.method == HttpMethod.Get) {
                assertEquals(3, step++)
                assertEquals("/IPlayerService/GetOwnedGames/v1/", req.url.encodedPath)
                assertEquals(access, req.url.parameters["access_token"])
                assertEquals(account, req.url.parameters["steamid"])
                assertEquals("true", req.url.parameters["include_played_free_games"])
                assertEquals("true", req.url.parameters["include_appinfo"])
                assertEquals("english", req.url.parameters["language"])
                return@mock respond("""{"response":{"games":[{"appid":620,"name":"Test","playtime_forever":123},
                    {"appid":1,"playtime_forever":0},{"appid":2},{"appid":3,"playtime_forever":-1}]}}""", headers = json)
            }
            assertEquals(HttpMethod.Post, req.method)
            assertTrue(req.url.parameters.isEmpty())
            val form = parseQueryString(req.body.toByteArray().decodeToString())
            val input = Json.parseToJsonElement(checkNotNull(form["input_json"])).jsonObject
            if (step++ == 0) {
                assertEquals("/IAuthenticationService/BeginAuthSessionViaQR/v1/", req.url.encodedPath)
                val device = input.getValue("device_details").jsonObject
                assertEquals("Momently", device.field("device_friendly_name"))
                assertEquals("2", device.field("platform_type"))
                respond(begin, headers = json)
            } else {
                assertEquals("/IAuthenticationService/PollAuthSessionStatus/v1/", req.url.encodedPath)
                assertEquals("ZmFrZS1zaWduLWlu", input.field("request_id"))
                if (step == 2) {
                    assertEquals("101", input.field("client_id"))
                    respond("""{"response":{"new_client_id":"202","new_challenge_url":"$second"}}""", headers = json)
                } else {
                    assertEquals("202", input.field("client_id"))
                    respond(approved, headers = json)
                }
            }
        }.use { client ->
            val result = steamSignIn(client) { displayed.add(it) }
            assertEquals(listOf(first, second), displayed)
            assertEquals(4, step)
            assertEquals(listOf(123L, 0L, null), result.games.map { it.minutes })
            assertEquals(1, result.skipped)
            assertTrue(result.games.all { it.accountId == account && it.store == GameStore.STEAM })
            assertFalse(access in result.toString())
        }
    }

    @Test fun remembersOnlyWhenRequestedAndReusesTheBoundAccountWithoutTheApiKey() = runTest {
        val backend = object : VaultStore {
            val entries = mutableMapOf<String, String>()
            override fun read(key: String) = entries[key]
            override fun write(key: String, value: String) { entries[key] = value }
            override fun delete(key: String) { entries.remove(key) }
        }
        val vault = BoundVault { backend }
        val apiAccount = "76561198000000002"
        vault.saveSteamLogin(apiAccount, "a".repeat(32))
        var scans = 0
        var reads = 0
        val service = OnlineMetadata(vault) {
            mock { req ->
                val body = when {
                    "BeginAuthSessionViaQR" in req.url.encodedPath -> begin
                    "PollAuthSessionStatus" in req.url.encodedPath -> approved
                    else -> {
                        reads++
                        assertEquals(if (reads == 1) "english" else "schinese", req.url.parameters["language"])
                        assertEquals(account, req.url.parameters["steamid"])
                        assertNull(req.headers["x-webapi-key"])
                        """{"response":{"games":[{"appid":42,"playtime_forever":42}]}}"""
                    }
                }
                respond(body, headers = json)
            }
        }
        try {
            val store = GameStore.STEAM
            val original = service.signIn(store) { scans++ }
            assertNull(service.signedInAccount(store))
            assertEquals(original, service.signIn(store, remember = true, language = "zh") { scans++ })
            assertEquals(account, service.signedInAccount(store))
            assertTrue(backend.entries.values.none { "never-use-this" in it })
            assertEquals(original, service.syncSignedIn(store, "zh-Hans"))
            assertEquals(2, scans)
            assertEquals(3, reads)
            service.forgetSignIn(store)
            assertNull(service.signedInAccount(store))
            assertEquals(apiAccount, service.steamAccount())
            assertFailsWith<StoreSessionExpiredException> { service.syncSignedIn(store) }
        } finally { service.close() }
    }

    @Test fun rejectsForeignOrMismatchedChallengesAndRefreshOnlyResponses() = runTest {
        for (url in listOf("https://s.team.example/q/1/101", "http://s.team/q/1/101", second)) {
            mock { respond(begin.replace(first, url), headers = json) }.use {
                assertFailsWith<StoreSignInUnavailableException> {
                    steamSignIn(it) { fail("Untrusted challenge") }
                }
            }
        }
        var requests = 0
        mock {
            assertEquals(HttpMethod.Post, it.method)
            if (requests++ == 0) respond(begin, headers = json)
            else respond("""{"response":{"refresh_token":"never-use-this"}}""", headers = json)
        }.use {
            assertFailsWith<StoreSignInUnavailableException> { steamSignIn(it) {} }
            assertEquals(2, requests)
        }
    }

    @Test fun cancellationStopsPollingAndNoCredentialsEscapeNetworkFailures() = runTest {
        var requests = 0
        mock {
            requests++
            respond(begin, headers = json)
        }.use { client ->
            val displayed = CompletableDeferred<Unit>()
            val task = launch { steamSignIn(client) { displayed.complete(Unit) } }
            displayed.await()
            task.cancelAndJoin()
            assertEquals(1, requests)
        }
        requests = 0
        mock { req ->
            when (requests++) {
                0 -> respond(begin, headers = json)
                1 -> respond(approved, headers = json)
                else -> error(req.url.toString())
            }
        }.use {
            val error = assertFailsWith<StoreSignInUnavailableException> { steamSignIn(it) {} }
            assertEquals(3, requests)
            assertNull(error.cause)
            assertFalse(access in error.toString())
        }
    }

    @Test fun expiryOffersRetryInsteadOfReportingUserCancellation() = runTest {
        var requests = 0
        mock { req ->
            assertEquals(HttpMethod.Post, req.method)
            if (requests++ == 0) respond(begin.replace(":5,", ":60,"), headers = json)
            else respond("""{"response":{"had_remote_interaction":false}}""", headers = json)
        }.use {
            assertFailsWith<StoreSignInUnavailableException> { steamSignIn(it) {} }
            assertEquals(4, requests)
        }
    }

    @Test fun handlesThrottlingRejectionAndRedirectsWithoutFurtherRequests() = runTest {
        mock { respond("", HttpStatusCode.TooManyRequests) }.use {
            assertFailsWith<ProviderBusyException> { steamSignIn(it) {} }
        }
        mock { respond("", headers = headersOf("X-EResult", "52")) }.use {
            assertFailsWith<ProviderAccessException> { steamSignIn(it) {} }
        }
        mock { req ->
            assertEquals("api.steampowered.com", req.url.host)
            respond("", HttpStatusCode.TemporaryRedirect, headersOf(HttpHeaders.Location, "https://example.org/"))
        }.use {
            assertFailsWith<StoreSignInUnavailableException> { steamSignIn(it) {} }
        }
    }
}
