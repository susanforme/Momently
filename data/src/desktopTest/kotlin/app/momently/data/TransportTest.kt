package app.momently.data

import app.momently.data.providers.ProviderTransport
import app.momently.data.providers.checkedCoverUrl
import app.momently.media.ArtworkSource
import app.momently.media.MAX_ARTWORK_BYTES
import app.momently.media.ProviderBusyException
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.http.headers
import kotlin.test.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class TransportTest {
    private val endpoint = "https://example.org/search"
    private val json = headersOf(HttpHeaders.ContentType, "application/json; charset=utf-8")
    private val png = headersOf(HttpHeaders.ContentType, "image/png")

    private fun withTransport(
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
        block: suspend ProviderTransport.() -> Unit,
    ) = runBlocking {
        HttpClient(MockEngine) {
            followRedirects = false
            engine { addHandler(handler) }
        }.use { client ->
            withTimeout(10_000) { ProviderTransport(client).block() }
        }
    }

    @Test
    fun preservesUnicodeAndQueryDelimitersAsOneParameter() {
        val query = "星海 & A+B?x=2#summer 100%"
        val body = """{"title":"星海"}"""
        withTransport({ request ->
            assertEquals(setOf("q"), request.url.parameters.names())
            assertEquals(query, request.url.parameters["q"])
            assertEquals("application/json", request.headers[HttpHeaders.Accept])
            assertTrue(request.headers[HttpHeaders.UserAgent].orEmpty().startsWith("Momently/"))
            respond(body, headers = json)
        }) {
            assertEquals(body, get(endpoint, mapOf("q" to query)))
        }
    }

    @Test
    fun rejectsRedirectsWithoutFollowingAndMapsBusyResponses() {
        val hits = mutableListOf<String>()
        withTransport({ request ->
            hits += request.url.host
            when (request.url.encodedPath) {
                "/redirect" -> respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://other.example/"))
                "/busy" -> respond("", HttpStatusCode.TooManyRequests)
                "/offline" -> respond("", HttpStatusCode.ServiceUnavailable)
                else -> respond("", HttpStatusCode.NotFound)
            }
        }) {
            val host = "https://example.org"
            assertFailsWith<IllegalStateException> { cover("$host/redirect") }
            assertFailsWith<ProviderBusyException> { get("$host/busy", emptyMap()) }
            assertFailsWith<ProviderBusyException> { cover("$host/offline") }
            assertFailsWith<IllegalStateException> { get("$host/missing", emptyMap()) }
            assertFailsWith<IllegalArgumentException> { get("http://example.org", emptyMap()) }
            assertEquals(List(4) { "example.org" }, hits)
        }
    }

    @Test
    fun enforcesByteLimitsEvenWithoutContentLength() = withTransport({ request ->
        if (request.url.encodedPath == "/search") respond(ByteArray(2 * 1024 * 1024 + 1), headers = json)
        else respond(ByteArray(MAX_ARTWORK_BYTES + 1), headers = png)
    }) {
        assertFailsWith<IllegalArgumentException> { get(endpoint, emptyMap()) }
        assertFailsWith<IllegalArgumentException> { cover("https://example.org/cover") }
    }

    @Test
    fun rejectsWrongContentTypesAndEmptyBody() = withTransport({ request ->
        when (request.url.encodedPath) {
            "/search" -> respond("{}", headers = headersOf(HttpHeaders.ContentType, "text/html"))
            "/empty" -> respond("", headers = png)
            "/image" -> respond(byteArrayOf(1, 2), headers = png)
            else -> respond("{}", headers = json)
        }
    }) {
        assertFailsWith<IllegalArgumentException> { get(endpoint, emptyMap()) }
        assertFailsWith<IllegalArgumentException> { cover("https://example.org/json") }
        assertFailsWith<IllegalArgumentException> { cover("https://example.org/empty") }
        assertContentEquals(byteArrayOf(1, 2), cover("https://example.org/image").bytes)
    }

    @Test
    fun prohibitsCachingWhenOfflineReuseOrResizingIsDisallowed() = withTransport({
        respond(byteArrayOf(1), headers = headers {
            append(HttpHeaders.ContentType, "image/png")
            append(HttpHeaders.CacheControl, "public, max-age=60")
            append(HttpHeaders.CacheControl, "no-store")
        })
    }) {
        assertFailsWith<IllegalArgumentException> { cover("https://example.org/image") }
    }

    @Test
    fun coverAddressesRejectCredentialsPrivateHostsAndWrongProvider() {
        val custom = "https://images.example.org/cover.png"
        val tv = "https://static.tvmaze.com/uploads/images/medium_portrait/1/42.jpg"
        assertEquals(custom, checkedCoverUrl(ArtworkSource.URL, " $custom "))
        assertEquals(tv, checkedCoverUrl(ArtworkSource.TVMAZE, tv))
        assertFailsWith<IllegalArgumentException> { checkedCoverUrl(ArtworkSource.FILE, custom) }
        assertFailsWith<IllegalArgumentException> { checkedCoverUrl(ArtworkSource.TVMAZE, custom) }
        for (address in listOf(
            "http://images.example.org/a", "https://user:password@example.org/a", "$custom?token=private",
            "$custom#fragment", "https://example.org:8443/a", "https://localhost/a", "https://127.0.0.1/a",
            "https://media.local/a", "https://service.internal/a", "https://example.org/a b",
        )) {
            assertFailsWith<IllegalArgumentException> { checkedCoverUrl(ArtworkSource.URL, address) }
        }
    }
}
