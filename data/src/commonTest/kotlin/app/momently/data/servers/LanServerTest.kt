package app.momently.data.servers

import app.momently.media.ServerError
import app.momently.media.ServerFailure
import app.momently.media.ServerKind
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.request.get
import io.ktor.http.*
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class LanServerTest {
    @Test
    fun normalizesPrivateIPv4AddressesAndPreservesNonDefaultPorts() {
        val kind = ServerKind.EMBY
        assertEquals("http://192.168.1.2:8096/emby", serverBaseUrl(kind, " http://192.168.1.2:8096/ "))
        assertEquals("http://10.0.0.1/tv/emby", serverBaseUrl(kind, "http://10.0.0.1:80/tv/emby/"))
        assertEquals("http://172.16.0.1:443/emby", serverBaseUrl(kind, "http://172.16.0.1:443"))
        assertEquals("http://172.31.255.254/tv", serverBaseUrl(ServerKind.JELLYFIN, "http://172.31.255.254/tv/"))
    }

    @Test
    fun rejectsPublicAmbiguousAndCredentialBearingHttpAddresses() {
        for (host in listOf(
            "172.15.255.255", "172.32.0.1", "192.169.0.1", "192.167.255.255", "11.0.0.1",
            "example.org", "nas.local", "192.168.1.2.example.org", "192.168.001.2", "10.0.0.256",
            "10.1", "167772161", "10.0.0.1@other.test", "reader@10.0.0.1", "10.0.0.1?key=test",
            "10.0.0.1/a/../api", "10.0.0.1:0", "169.254.169.254", "127.0.0.1",
        )) {
            val failure = assertFailsWith<ServerFailure>(host) {
                serverBaseUrl(ServerKind.EMBY, "http://$host")
            }
            assertEquals(ServerError.ADDRESS, failure.reason)
        }
    }

    @Test
    fun cleartextIsBoundToAnExplicitServerRequestAndRedirectsAreRejected() = runTest {
        val address = "http://192.168.1.2:8096"
        for (kind in ServerKind.entries) {
            val root = if (kind == ServerKind.EMBY) "/emby" else ""
            val paths = mutableListOf<String>()
            HttpClient(MockEngine) {
                followRedirects = false
                install(MediaTransportPolicy)
                engine {
                    addHandler { request ->
                        assertEquals(URLProtocol.HTTP, request.url.protocol)
                        assertEquals("192.168.1.2", request.url.host)
                        assertEquals(8096, request.url.port)
                        paths += request.url.encodedPath
                        if (paths.size == 1) {
                            respond(
                                """{"User":{"Id":"u","Name":"reader"},"ServerId":"s","AccessToken":"fixture"}""",
                                headers = headersOf(HttpHeaders.ContentType, "application/json"),
                            )
                        } else respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "http://other.test"))
                    }
                }
            }.use { client ->
                assertFailsWith<ServerFailure> { client.get("$address/other") }
                assertFailsWith<ServerFailure> { client.get("http://example.org") }
                val api: ServerApi = if (kind == ServerKind.EMBY) EmbyApi(client) else JellyfinApi(client)
                val session = api.authenticate("device", "Home", "$address/", "reader", "fixture")
                assertEquals(address + root, session.profile.baseUrl)
                assertEquals(ServerError.ADDRESS, assertFailsWith<ServerFailure> { api.views(session) }.reason)
                val views = if (kind == ServerKind.EMBY) "/emby/Users/u/Views" else "/UserViews"
                assertEquals(listOf("$root/Users/AuthenticateByName", views), paths)
            }
        }
    }
}
