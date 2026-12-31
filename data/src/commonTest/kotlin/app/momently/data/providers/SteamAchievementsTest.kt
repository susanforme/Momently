package app.momently.data.providers

import app.momently.media.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.*
import kotlin.io.encoding.Base64
import kotlin.test.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest

class SteamAchievementsTest {
    private val account = "76561198000000001"
    private val key = "aB01".repeat(8)
    private val schema = "/ISteamUserStats/GetSchemaForGame/v2/"
    private val player = "/ISteamUserStats/GetPlayerAchievements/v1/"
    private val json = headersOf(HttpHeaders.ContentType, "application/json; charset=UTF-8")
    private val icon = "https://media.steampowered.com/steamcommunity/public/images/apps/620/" + "b".repeat(40) + ".jpg"
    private val gray = "https://shared.fastly.steamstatic.com/community_assets/images/apps/620/SURVIVE_CONTAINER_RIDE_BW.png"
    private val definitions = """{"game":{"availableGameStats":{"achievements":[
        {"name":"JUMP","displayName":"跳跃","description":"跳过墙壁","hidden":0,"icon":"$icon","icongray":"$gray"},
        {"name":"SECRET","displayName":"秘密","hidden":1,"icon":"https://evil.example/icon","icongray":"$gray"}
    ]}}}"""
    private val result = """{"playerstats":{"steamID":"$account","success":true,"achievements":[
        {"apiname":"SECRET","achieved":0,"unlocktime":0},
        {"apiname":"JUMP","achieved":1,"unlocktime":1700000000}]}}"""
    private val jump = GameAchievement("JUMP", "跳跃", "跳过墙壁", false, icon, gray, true, 1700000000L)
    private val secret = GameAchievement("SECRET", "秘密", "", true, null, gray, false, null)

    private fun mock(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) =
        HttpClient(MockEngine) {
            followRedirects = false
            engine { addHandler(handler) }
        }

    private suspend fun HttpClient.load(
        known: List<GameAchievement> = emptyList(), refresh: Boolean = false, language: String = "zh-Hans",
    ) = fetchSteamAchievements(this, account, "620", language, key, known, refresh)

    @Test fun combinesByExactCodeAndUsesTheUserKeyOnlyInHeaders() = runTest {
        val paths = mutableListOf<String>()
        mock { request ->
            assertEquals(HttpMethod.Get, request.method)
            assertEquals(URLProtocol.HTTPS, request.url.protocol)
            assertEquals("api.steampowered.com", request.url.host)
            assertEquals(key, request.headers["x-webapi-key"])
            assertEquals("no-store", request.headers[HttpHeaders.CacheControl])
            assertNull(request.headers[HttpHeaders.Cookie])
            assertNull(request.headers[HttpHeaders.Authorization])
            assertFalse(key in request.url.toString())
            val parameters = request.url.parameters
            assertEquals("schinese", parameters["l"])
            assertEquals("620", parameters["appid"])
            assertNull(parameters["key"])
            assertNull(parameters["access_token"])
            paths += request.url.encodedPath
            if (request.url.encodedPath == schema) {
                assertNull(parameters["steamid"])
                respond(definitions, headers = json)
            } else {
                assertEquals(account, parameters["steamid"])
                respond(result, headers = json)
            }
        }.use { client ->
            val achievements = client.load()
            assertEquals(listOf(jump, secret), achievements)
            assertEquals(icon, achievements.first().visibleIcon)
            assertNull(achievements.last().visibleIcon)
            assertEquals(listOf(schema, player), paths)
        }
    }

    @Test fun reusesDefinitionsUntilCodesChangeOrARefreshIsRequested() = runTest {
        val paths = mutableListOf<String>()
        mock { request ->
            paths += request.url.encodedPath
            assertEquals("english", request.url.parameters["l"])
            val data = if (request.url.encodedPath == schema) definitions else result.replace("1700000000", "0")
            respond(data, headers = json)
        }.use { client ->
            val known = listOf(jump, secret)
            val expected = listOf(jump.copy(unlockedAt = null), secret)
            assertEquals(expected, client.load(known, language = "en"))
            assertEquals(listOf(player), paths)
            paths.clear()
            assertEquals(expected, client.load(listOf(secret), language = "en"))
            assertEquals(listOf(player, schema), paths)
            paths.clear()
            assertEquals(expected, client.load(known, refresh = true, language = "en"))
            assertEquals(listOf(schema, player), paths)
        }
    }

    @Test fun onlyAnExplicitlyEmptyOrStatsOnlySchemaMeansNoAchievements() = runTest {
        for (fields in listOf(""""achievements":[]""", """"stats":[]""")) {
            mock {
                assertEquals(schema, it.url.encodedPath)
                respond("""{"game":{"availableGameStats":{$fields}}}""", headers = json)
            }.use { assertTrue(it.load().isEmpty()) }
        }
        for (bad in listOf("{}", """{"game":{}}""", definitions.replace("SECRET", "JUMP"))) {
            mock { respond(bad, headers = json) }.use {
                assertFailsWith<StoreSignInUnavailableException> { it.load() }
            }
        }
    }

    @Test fun rejectsWrongAccountDuplicateCodesAndPartialSnapshots() = runTest {
        for (bad in listOf(
            result.replace(account, "76561198000000002"),
            result.replace("SECRET", "JUMP"),
            result.replace("SECRET", "UNEXPECTED"),
            result.replace("true", "false"),
            result.replace(""""achieved":0""", """"achieved":2"""),
        )) {
            mock { respond(if (it.url.encodedPath == schema) definitions else bad, headers = json) }.use {
                assertFailsWith<StoreSignInUnavailableException> { it.load() }
            }
        }
    }

    @Test fun distinguishesPrivateProfilesInvalidKeysAndRateLimits() = runTest {
        for (status in listOf(HttpStatusCode.OK, HttpStatusCode.Forbidden)) {
            mock { respond("""{"playerstats":{"success":false,"error":"Profile is not public"}}""", status, json) }.use {
                assertFailsWith<StoreHiddenException> { it.load(listOf(jump)) }
            }
        }
        mock { respond("denied", HttpStatusCode.Forbidden) }.use {
            assertFailsWith<ProviderAccessException> { it.load() }
        }
        mock { respond("", HttpStatusCode.TooManyRequests) }.use {
            assertFailsWith<ProviderBusyException> { it.load() }
        }
        mock { respond("{}", headers = headersOf("X-EResult", "84")) }.use {
            assertFailsWith<ProviderBusyException> { it.load() }
        }
    }

    @Test fun rejectsUnsafeInputsBeforeNetworkAndDiscardsTransportDiagnostics() = runTest {
        mock { fail("No outbound request allowed") }.use {
            assertFailsWith<ProviderAccessException> {
                fetchSteamAchievements(it, account, "620", "en", "", emptyList(), false)
            }
            for (id in listOf("0", "0620", "620?other=1", "https://evil.example/")) {
                assertFailsWith<StoreSignInUnavailableException> {
                    fetchSteamAchievements(it, account, id, "en", key, emptyList(), false)
                }
            }
        }
        HttpClient(MockEngine { fail("Redirect-enabled clients are unsafe") }).use {
            assertFailsWith<StoreSignInUnavailableException> { it.load() }
        }
        mock { error("private header: $key") }.use {
            val error = assertFailsWith<StoreSignInUnavailableException> { it.load() }
            assertFalse(key in error.toString())
            assertNull(error.cause)
        }
        mock { throw CancellationException() }.use {
            assertFailsWith<CancellationException> { it.load() }
        }
    }

    @Test fun restrictsIconRequestsToTheSameGameAndNeverSendsCredentials() = runTest {
        val png = Base64.decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jRZkAAAAASUVORK5CYII=")
        for (url in listOf(
            gray.replace("https:", "http:"), gray.replace("steamstatic.com", "steamstatic.com.example.org"),
            gray.replace("/620/", "/400/"), gray + "?token=x", gray.replace("620/", "620/../"),
            gray.replace("620/", "620/%2f"), gray.replace("https://", "https://user@"),
        )) assertFalse(validSteamAchievementIcon(url, "620"), url)
        mock {
            assertEquals(gray, it.url.toString())
            assertNull(it.headers["x-webapi-key"])
            assertNull(it.headers[HttpHeaders.Cookie])
            assertNull(it.headers[HttpHeaders.Authorization])
            respond(png, headers = headersOf(HttpHeaders.ContentType, "image/png"))
        }.use {
            assertContentEquals(png, fetchSteamAchievementIcon(it, "620", gray))
            assertFailsWith<StoreSignInUnavailableException> { fetchSteamAchievementIcon(it, "400", gray) }
        }
        for ((type, bytes) in listOf(
            "text/html" to png, "image/jpeg" to png, "image/png" to ByteArray(512 * 1024 + 1),
        )) {
            mock { respond(bytes, headers = headersOf(HttpHeaders.ContentType, type)) }.use {
                assertFailsWith<StoreSignInUnavailableException> { fetchSteamAchievementIcon(it, "620", gray) }
            }
        }
    }

    @Test fun publicArtworkUsesOnlyAppIdAndMapsExactCodesAndSafePaths() = runTest {
        val service = mock { request ->
            assertEquals("https://api.steampowered.com/IPlayerService/GetGameAchievements/v1/?appid=620&language=english",
                request.url.toString())
            assertNull(request.headers["x-webapi-key"])
            assertNull(request.headers[HttpHeaders.Authorization])
            assertNull(request.headers[HttpHeaders.Cookie])
            respond("""{"response":{"achievements":[
                {"internal_name":"ACH.a","icon":"color.jpg","icon_gray":"gray"},
                {"internal_name":"ACH.A","icon":"../color.png","icon_gray":"https://example.com/a.jpg"}
            ]}}""", headers = json)
        }
        try {
            val urls = fetchPublicSteamIcons(service, "620")
            val base = "https://shared.steamstatic.com/community_assets/images/apps/620/"
            assertEquals(base + "color.jpg", urls.getValue("ACH.a").unlocked)
            assertEquals(base + "gray.jpg", urls.getValue("ACH.a").locked)
            assertNull(urls.getValue("ACH.A").locked)
            assertNull(urls.getValue("ACH.A").unlocked)
            assertNull(steamIconUrl("400", base + "color.jpg"))
            assertNull(steamIconUrl("620", "x.jpg?app=1"))
        } finally { service.close() }
    }

    @Test fun ambiguousOrForeignPublicDefinitionsAreRejected() = runTest {
        for (body in listOf("""{"appid":400,"achievements":[]}""",
            """{"achievements":[{"internal_name":"a"},{"internal_name":"a"}]}""")) {
            val service = mock { respond("""{"response":$body}""", headers = json) }
            try {
                assertFailsWith<StoreSignInUnavailableException> { fetchPublicSteamIcons(service, "620") }
            } finally { service.close() }
        }
    }
}
