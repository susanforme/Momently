package app.momently.data.providers

import app.momently.media.GamePage
import app.momently.media.ProviderBusyException
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.*
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class SteamStoreSearchTest {
    @Test
    fun sendsOnlyTheTitleAndStorefrontAndKeepsDistinctAppIds() = runTest {
        val service = OnlineMetadata(null) {
            HttpClient(MockEngine { request ->
                assertEquals(URLProtocol.HTTPS, request.url.protocol)
                assertEquals("store.steampowered.com", request.url.host)
                assertEquals("/api/storesearch/", request.url.encodedPath)
                assertEquals(setOf("term", "l", "cc"), request.url.parameters.names())
                assertEquals("黑神话 & 続", request.url.parameters["term"])
                assertEquals("schinese", request.url.parameters["l"])
                assertEquals("CN", request.url.parameters["cc"])
                assertNull(request.headers[HttpHeaders.Authorization])
                assertNull(request.headers[HttpHeaders.Cookie])
                assertNull(request.headers["x-webapi-key"])
                respond("""{"items":[
                    {"type":"app","id":2358720,"name":"黑神话：悟空","tiny_image":"https://bad.example/cover"},
                    {"type":"app","id":2358720,"name":"Duplicate"},
                    {"type":"app","id":42,"name":"黑神话：悟空"},
                    {"type":"sub","id":2,"name":"Package"},
                    {"type":"bundle","id":3,"name":"Bundle"},
                    {"type":"app","id":0,"name":"Zero"},
                    {"type":"app","id":"https://store.steampowered.com/app/620","name":"Not an ID"},
                    {"type":"app","id":4,"name":42},
                    {"type":"app","id":5,"name":" "}
                ]}""", headers = headersOf(HttpHeaders.ContentType, "application/json; charset=utf-8"))
            })
        }
        try {
            val hits = service.searchSteamGames(" 黑神话 & 続 ", "zh-CN")
            assertEquals(listOf("2358720", "42").map {
                checkNotNull(GamePage.Steam.resolve(it)).copy(title = "黑神话：悟空")
            }, hits)
        } finally {
            service.close()
        }
    }

    @Test
    fun distinguishesNoResultsFromBusyAndMalformedResponses() = runTest {
        val offline = MetadataHttp { _, _ -> error("Unexpected network request") }
        assertTrue(searchSteamStore(offline, "  ", "en").isEmpty())
        assertFailsWith<IllegalArgumentException> { searchSteamStore(offline, "x".repeat(257), "en") }
        val empty = MetadataHttp { _, params ->
            assertEquals(mapOf("term" to "Portal 2", "l" to "english", "cc" to "US"), params)
            """{"total":0,"items":[]}"""
        }
        assertTrue(searchSteamStore(empty, "Portal 2", "en-US").isEmpty())
        assertFailsWith<ProviderBusyException> {
            searchSteamStore({ _, _ -> throw ProviderBusyException() }, "Portal", "en")
        }
        assertFailsWith<IllegalStateException> {
            searchSteamStore({ _, _ -> """{"error":"Unavailable"}""" }, "Portal", "en")
        }
    }
}
