package app.momently.data.providers

import app.momently.media.GamePage
import app.momently.media.ProviderAccessException
import app.momently.media.ProviderBusyException
import app.momently.media.WikiFacts
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.*
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.*

class SteamDetailsTest {
    @Test
    fun queriesOnlyTheAppIdAndReturnsLocalizedStoreFieldsWithoutUntrustedLinks() = runTest {
        val service = OnlineMetadata(null) {
            HttpClient(MockEngine { request ->
                assertEquals(URLProtocol.HTTPS, request.url.protocol)
                assertEquals("store.steampowered.com", request.url.host)
                assertEquals("/api/appdetails/", request.url.encodedPath)
                assertEquals(setOf("appids", "l", "cc", "filters"), request.url.parameters.names())
                assertEquals("2358720", request.url.parameters["appids"])
                assertEquals("schinese", request.url.parameters["l"])
                assertEquals("CN", request.url.parameters["cc"])
                assertNull(request.headers["x-webapi-key"])
                assertNull(request.headers[HttpHeaders.Authorization])
                respond("""{"2358720":{"success":true,"data":{
                    "type":"game","name":"黑神话：悟空","steam_appid":2358720,"header_image":"https://bad.example/image",
                    "developers":["Game Science","Game Science",false],"publishers":["","Game Science"],
                    "platforms":{"windows":true,"mac":false,"linux":"true"},
                    "genres":[{"description":"动作"},{"description":"冒险"},{"description":25}],
                    "release_date":{"coming_soon":false,"date":"2024 年 8 月 19 日"}
                }}}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
            })
        }
        try {
            val result = service.steamDetails("2358720", "zh-CN")
            assertEquals(checkNotNull(GamePage.Steam.resolve("2358720")).copy(title = "黑神话：悟空"), result.candidate)
            assertEquals(WikiFacts(
                developers = listOf("Game Science"), publishers = listOf("Game Science"),
                platforms = listOf("Windows"), genres = listOf("动作", "冒险"), dates = listOf(LocalDate(2024, 8, 19)),
            ), result.facts)
        } finally {
            service.close()
        }
    }

    @Test
    fun missingLocalizedResponseRetriesTheSameAppInEnglish() = runTest {
        val locales = mutableListOf<String>()
        val http = MetadataHttp { _, params ->
            assertEquals("620", params["appids"])
            locales += params.getValue("l")
            if (params["cc"] == "CN") """{"620":{"success":false}}"""
            else """{"620":{"success":true,"data":{"steam_appid":620,"name":"Portal 2","type":"game",
                "release_date":{"coming_soon":false,"date":"Apr 18, 2011"}}}}"""
        }
        val result = loadSteamDetails(http, "620", "zh")
        assertEquals(listOf("schinese", "english"), locales)
        assertEquals("Portal 2", result.candidate.title)
        assertEquals(listOf(LocalDate(2011, 4, 18)), result.facts.dates)
    }

    @Test
    fun rejectsPastedUrlsMismatchedAppIdsAndNonGamesAndPreservesRateLimits() = runTest {
        val offline = MetadataHttp { _, _ -> error("Unexpected network request") }
        for (invalid in listOf("0", "00620", "620,400", "https://store.steampowered.com/app/620")) {
            assertFailsWith<IllegalArgumentException> { loadSteamDetails(offline, invalid, "zh") }
        }
        assertFailsWith<ProviderBusyException> {
            loadSteamDetails({ _, _ -> throw ProviderBusyException() }, "620", "zh")
        }
        val wrongId = MetadataHttp { _, _ ->
            """{"620":{"success":true,"data":{"steam_appid":400,"name":"Portal","type":"game"}}}"""
        }
        assertFailsWith<IllegalStateException> { loadSteamDetails(wrongId, "620", "zh") }
        val soundtrack = MetadataHttp { _, _ ->
            """{"440820":{"success":true,"data":{"steam_appid":440820,"name":"Soundtrack","type":"music"}}}"""
        }
        assertFailsWith<ProviderAccessException> { loadSteamDetails(soundtrack, "440820", "en") }
    }
}
