package app.momently.data.providers

import app.momently.media.ProviderAccessException
import app.momently.media.StoreSignInCancelledException
import app.momently.media.StoreSignInUnavailableException
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.URLDecoder
import kotlin.test.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class EpicAuthorizationTest {
    private class Attempt {
        val browser = CompletableDeferred<URI>()
        val listener = EpicAuthorization(port = 0, timeoutMillis = 10_000) { browser.complete(it) }
        lateinit var address: URI
        lateinit var state: String

        suspend fun ready() {
            val url = withTimeout(5_000) { browser.await() }
            assertEquals("https", url.scheme)
            assertEquals("www.epicgames.com", url.host)
            assertEquals("/id/authorize", url.path)
            val query = url.rawQuery.split('&').associate {
                it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), Charsets.UTF_8)
            }
            assertEquals("fixture", query["client_id"])
            assertEquals("code", query["response_type"])
            assertEquals("basic_profile", query["scope"])
            state = query.getValue("state")
            assertTrue(state.matches(Regex("[A-Za-z0-9_-]{43}")))
            address = URI(query.getValue("redirect_uri"))
            assertEquals("http", address.scheme)
            assertEquals("127.0.0.1", address.host)
            assertEquals("/epic/callback", address.path)
        }

        fun request(
            query: String, host: String = address.authority, path: String = address.path, method: String = "GET",
        ): String = Socket(address.host, address.port).use { client ->
            client.soTimeout = 3_000
            client.getOutputStream().write("$method $path?$query HTTP/1.1\r\nHost: $host\r\n\r\n".encodeToByteArray())
            client.getInputStream().readBytes().decodeToString()
        }

        fun assertClosed() {
            assertFailsWith<IOException> { Socket(address.host, address.port).close() }
        }
    }

    @Test fun rejectsUnrelatedRequestsThenAcceptsExactlyOneBoundCallback() = runBlocking {
        assertEquals("http://127.0.0.1:47631/epic/callback", EPIC_CALLBACK)
        val attempt = Attempt()
        val code = async { attempt.listener.authorize("fixture") }
        with(attempt) {
            ready()
            val valid = "state=$state&code=private%2Bcode"
            val invalid = listOf(
                request("state=wrong&code=private"),
                request(valid, host = "localhost:" + address.port),
                request(valid, host = address.authority + "\r\nHOST: " + address.authority),
                request(valid, path = "/other"),
                request(valid, method = "POST"),
                request(valid + "&%73tate=" + state),
                request(valid + "&error=access_denied"),
                request("state=$state&code=private%0D%0A"),
                request("state=$state&code=%ZZ"),
            )
            for (reply in invalid) {
                assertTrue(reply.startsWith("HTTP/1.1 400"))
                assertFalse(state in reply || "private" in reply)
            }
            val response = request(valid)
            assertTrue(response.startsWith("HTTP/1.1 200"))
            assertTrue("Cache-Control: no-store" in response && "Referrer-Policy: no-referrer" in response)
            assertFalse("private" in response || state in response)
            assertEquals("private+code", code.await())
            assertClosed()
        }
    }

    @Test fun denialConsumesOnlyItsOwnAttemptAndNeverDisplaysProviderMessages() = runBlocking {
        var previous = ""
        repeat(2) {
            val attempt = Attempt()
            val result = async {
                assertFailsWith<StoreSignInCancelledException> { attempt.listener.authorize("fixture") }
            }
            attempt.ready()
            assertNotEquals(previous, attempt.state)
            val reply = attempt.request("state=${attempt.state}&error=access_denied&error_description=private")
            assertFalse("private" in reply)
            result.await()
            attempt.assertClosed()
            previous = attempt.state
        }
    }

    @Test fun cancellingAnIncompleteRequestReleasesTheListener() = runBlocking {
        val attempt = Attempt()
        val pending = async { attempt.listener.authorize("fixture") }
        attempt.ready()
        Socket(attempt.address.host, attempt.address.port).use { client ->
            client.getOutputStream().write("GET /".encodeToByteArray())
            withTimeout(2_000) { pending.cancelAndJoin() }
        }
        attempt.assertClosed()
    }

    @Test fun bindingPrecedesBrowserAndFailuresNeverIncludeTheUrl() = runBlocking {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { occupied ->
            assertFailsWith<StoreSignInUnavailableException> {
                EpicAuthorization(port = occupied.localPort) { fail("Browser must stay closed") }.authorize("fixture")
            }
        }
        val error = assertFailsWith<StoreSignInUnavailableException> {
            EpicAuthorization(port = 0) { throw IOException(it.toString()) }.authorize("fixture")
        }
        assertFalse("state=" in error.stackTraceToString())
        assertFailsWith<StoreSignInUnavailableException> {
            EpicAuthorization(port = 0) { fail("Invalid client") }.authorize("bad&client")
        }
        assertFailsWith<ProviderAccessException> {
            EpicAuthorization(port = 0, timeoutMillis = 100) {}.authorize("fixture")
        }
        Unit
    }
}
