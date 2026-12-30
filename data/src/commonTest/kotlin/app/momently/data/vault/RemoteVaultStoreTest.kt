package app.momently.data.vault

import app.momently.media.VaultChanged
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.*
import kotlin.io.encoding.Base64
import kotlin.test.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*

class RemoteVaultStoreTest {
    private val old = byteArrayOf(0, 1, -1)
    private val fresh = byteArrayOf(9, 10)
    private val repo = "/repos/user/library"
    private val dav = "https://files.example:8443/dav/My%20Library/"
    private val metadata = """{"private":true,"full_name":"User/Library","default_branch":"archive"}"""
    private val sha = "a".repeat(40)
    private val block = "objects/" + "c".repeat(64)
    private val listing = """<d:multistatus xmlns:d="DAV:"><d:response><d:propstat>
        <d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop>
        <d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response></d:multistatus>"""

    private suspend fun fixture(
        github: Boolean,
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
        test: suspend VaultStore.() -> Unit,
    ) {
        HttpClient(MockEngine) {
            followRedirects = false
            engine { addHandler(handler) }
        }.use {
            remoteVaultStore(github, if (github) "user/library" else dav, "alex", "test-token", it).test()
        }
    }

    @Test
    fun githubUsesPrivateDefaultBranchAndFreshBlobSha() = runTest {
        var written = 0
        fixture(true, { request ->
            assertEquals("api.github.com", request.url.host)
            assertEquals("Bearer test-token", request.headers[HttpHeaders.Authorization])
            assertFalse("test-token" in request.url.toString())
            if (request.url.encodedPath == repo) return@fixture respondOk(metadata)
            assertEquals("$repo/contents/momently/head", request.url.encodedPath)
            if (request.method == HttpMethod.Get) {
                assertEquals("archive", request.url.parameters["ref"])
                respondOk("""{"type":"file","size":3,"path":"momently/head","content":"AAH/\n","encoding":"base64","sha":"$sha"}""")
            } else {
                assertEquals(HttpMethod.Put, request.method)
                val json = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
                assertEquals("archive", json.getValue("branch").jsonPrimitive.content)
                assertEquals(sha, json.getValue("sha").jsonPrimitive.content)
                assertEquals(Base64.encode(fresh), json.getValue("content").jsonPrimitive.content)
                written++
                respondOk("{}")
            }
        }) {
            assertContentEquals(old, read("head"))
            assertFailsWith<VaultChanged> { write("head", fresh, null) }
            assertFailsWith<VaultChanged> { write("head", fresh, fresh) }
            write("head", fresh, old.copyOf())
            assertEquals(1, written)
        }
    }

    @Test
    fun githubCreatesWithoutShaAndTreatsRacesAsChanges() = runTest {
        var conflict = false
        fixture(true, { request ->
            when (request.url.encodedPath) {
                repo -> respondOk(metadata)
                "$repo/contents" -> respondOk("[]")
                "$repo/contents/momently/$block" -> if (request.method == HttpMethod.Get) {
                    respond("", HttpStatusCode.NotFound)
                } else {
                    val payload = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
                    assertFalse("sha" in payload)
                    assertEquals("archive", payload.getValue("branch").jsonPrimitive.content)
                    respond("{}", if (conflict) HttpStatusCode.Conflict else HttpStatusCode.Created)
                }
                else -> fail("Unexpected URL")
            }
        }) {
            write(block, old, null)
            conflict = true
            assertFailsWith<VaultChanged> { write(block, fresh, null) }
        }
    }

    @Test
    fun githubRejectsPublicMissingOrRetargetedRepositories() = runTest {
        var response = metadata.replace("true", "false")
        fixture(true, { request ->
            assertEquals(HttpMethod.Get, request.method)
            if (request.url.encodedPath == repo) respondOk(response) else respond("", HttpStatusCode.NotFound)
        }) {
            assertFailsWith<IllegalStateException> { read("config") }
            response = metadata.dropLast(1) + ""","visibility":"internal"}"""
            assertFailsWith<IllegalStateException> { read("head") }
            response = metadata.replace("User/Library", "Other/Library")
            assertFailsWith<IllegalStateException> { read("config") }
            response = metadata
            assertFailsWith<IllegalStateException> { write("head", fresh, null) }
            response = metadata.replace("archive", "different")
            assertFailsWith<VaultChanged> { read("head") }
        }
    }

    @Test
    fun davCreatesOnlyUnderAReadableRootWithExclusivePut() = runTest {
        var allowed = false
        var mkcol = 0
        var writes = 0
        fixture(false, { request ->
            assertEquals("Basic " + Base64.encode("alex:test-token".encodeToByteArray()), request.headers[HttpHeaders.Authorization])
            assertTrue(request.url.toString().startsWith(dav))
            when (request.method.value) {
                "GET" -> respond("", HttpStatusCode.NotFound)
                "PROPFIND" -> {
                    assertEquals(dav, request.url.toString())
                    assertEquals("0", request.headers["Depth"])
                    if (allowed) respond(listing, HttpStatusCode.fromValue(207))
                    else respond("", HttpStatusCode.NotFound)
                }
                "MKCOL" -> {
                    assertEquals(dav + "objects/", request.url.toString())
                    mkcol++
                    respond("", if (mkcol == 1) HttpStatusCode.Created else HttpStatusCode.MethodNotAllowed)
                }
                "PUT" -> {
                    assertEquals(dav + block, request.url.toString())
                    assertEquals("*", request.headers[HttpHeaders.IfNoneMatch])
                    assertContentEquals(fresh, request.body.toByteArray())
                    writes++
                    respond("", if (writes == 1) HttpStatusCode.Created else HttpStatusCode.PreconditionFailed)
                }
                else -> fail("Unexpected method")
            }
        }) {
            assertFailsWith<IllegalStateException> { write(block, fresh, null) }
            assertEquals(0, mkcol)
            allowed = true
            assertNull(read("config"))
            write(block, fresh, null)
            assertFailsWith<VaultChanged> { write(block, fresh, null) }
            assertEquals(2, writes)
        }
    }

    @Test
    fun davRejectsMixedDeniedAndAmbiguousMultiStatusRoots() = runTest {
        for (response in listOf(
            listing.replace("200 OK", "403 Forbidden"),
            listing.replace("</d:response>", "<d:status>HTTP/1.1 401 Unauthorized</d:status></d:response>"),
            listing + listing,
            listing.replace("<d:collection/>", ""),
        )) {
            fixture(false, { request ->
                when (request.method.value) {
                    "GET" -> respond("", HttpStatusCode.NotFound)
                    "PROPFIND" -> respond(response, HttpStatusCode.fromValue(207))
                    else -> fail("An unreadable root must never trigger creation")
                }
            }) {
                assertFailsWith<IllegalStateException> { write(block, fresh, null) }
            }
        }
    }

    @Test
    fun davNeverOverwritesAChangedOrWeaklyValidatedHead() = runTest {
        var tag = """W/"weak""""
        var writes = 0
        fixture(false, { request ->
            assertEquals(dav + "sync", request.url.toString())
            if (request.method == HttpMethod.Get) {
                respond(old, headers = headersOf(HttpHeaders.ETag, tag))
            } else {
                assertEquals(HttpMethod.Put, request.method)
                assertEquals("\"strong\"", request.headers[HttpHeaders.IfMatch])
                assertNull(request.headers[HttpHeaders.IfNoneMatch])
                writes++
                respond("", if (writes == 1) HttpStatusCode.NoContent else HttpStatusCode.PreconditionFailed)
            }
        }) {
            assertContentEquals(old, read("sync"))
            assertFailsWith<IllegalStateException> { write("sync", fresh, old) }
            tag = "\"strong\""
            assertFailsWith<VaultChanged> { write("sync", fresh, fresh) }
            assertEquals(0, writes)
            write("sync", fresh, old.copyOf())
            assertFailsWith<VaultChanged> { write("sync", fresh, old) }
        }
    }

    @Test
    fun invalidLocationsPathsAndOversizedPayloadsNeverSendCredentials() = runTest {
        HttpClient(MockEngine) {
            engine { addHandler { fail("Unexpected request") } }
        }.use { client ->
            for (address in listOf("http://host", "https://u:p@host", "https://host/%2e%2e", "https://host/a?token=x", "https://host/#x")) {
                assertFailsWith<IllegalStateException> { remoteVaultStore(false, address, "alex", "test-token", client) }
            }
            for (repo in listOf("me/../other", "me/..", "user/repo?query", "https://github.com/user/repo")) {
                assertFailsWith<IllegalStateException> { remoteVaultStore(true, repo, "", "test-token", client) }
            }
            val store = remoteVaultStore(false, dav, "alex", "test-token", client)
            for (path in listOf("versions/abc", "head/../sync", "/config", "https://other")) {
                assertFailsWith<IllegalStateException> { store.read(path) }
            }
            assertFailsWith<IllegalStateException> { store.write("head", ByteArray(512 * 1024 + 1), null) }
        }
    }

    @Test
    fun authRedirectsOversizedAndNetworkErrorsFailWithoutLeakingCredentials() = runTest {
        var step = 0
        fixture(false, { request ->
            assertEquals("files.example", request.url.host)
            when (step++) {
                0 -> respond("test-token", HttpStatusCode.Unauthorized)
                1 -> respondRedirect("https://elsewhere.example")
                2 -> respond(ByteArray(512 * 1024 + 1))
                else -> error("network fault containing test-token")
            }
        }) {
            repeat(4) {
                val failure = assertFailsWith<IllegalStateException> { read("head") }
                generateSequence<Throwable>(failure) { it.cause }.forEach { assertEquals("Remote vault unavailable", it.message) }
            }
            assertEquals(4, step)
        }
    }
}
