package app.momently.data.vault

import app.momently.media.VaultSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlin.io.encoding.Base64
import kotlin.test.*
import kotlinx.coroutines.test.runTest

class JournalPointerTest {
    private suspend fun checkRemote(github: Boolean) {
        val repo = "/repos/user/library"
        val salt = Base64.encode(ByteArray(16))
        val check = Base64.encode("Momently vault v1".encodeToByteArray())
        val config = """{"version":1,"encrypted":false,"salt":"$salt","check":"$check"}"""
        val keys = mutableListOf<String>()
        var revision = "a".repeat(64)
        var limited = false
        HttpClient(MockEngine) {
            followRedirects = false
            engine {
                addHandler { request ->
                    assertEquals(HttpMethod.Get, request.method)
                    val path = request.url.encodedPath
                    if (github && path == repo) {
                        return@addHandler respondOk("""{"private":true,"full_name":"user/library","default_branch":"main"}""")
                    }
                    val key = path.substringAfterLast('/')
                    keys.add(key)
                    if (limited) return@addHandler respond("", HttpStatusCode.TooManyRequests)
                    val value = when (key) {
                        "sync" -> revision
                        "config" -> config
                        else -> fail("Unexpected data transfer")
                    }
                    if (github) {
                        val content = Base64.encode(value.encodeToByteArray())
                        val sha = revision.take(40)
                        respondOk("""{"type":"file","size":${value.length},"path":"momently/$key","content":"$content","encoding":"base64","sha":"$sha"}""")
                    } else respond(value, headers = headersOf(HttpHeaders.ETag, "\"$revision\""))
                }
            }
        }.use { client ->
            val location = if (github) "user/library" else "https://dav.example/library/"
            val store = remoteVaultStore(github, location, "user", "test-token", client)
            val versions = Versions.open(store, VaultSettings(encrypted = false), "sync")
            assertEquals(revision, versions.current)
            keys.clear()
            assertFalse(versions.versionChanged())
            limited = true
            assertFailsWith<IllegalStateException> { versions.versionChanged() }
            limited = false
            revision = "b".repeat(64)
            assertTrue(versions.versionChanged())
            assertEquals(listOf("sync", "sync", "sync"), keys)
        }
    }

    @Test fun githubChecksThePinnedPrivateBranchWithoutReadingObjects() = runTest { checkRemote(true) }
    @Test fun webDavPollingCanResumeAfterRateLimitingWithoutWrites() = runTest { checkRemote(false) }
}
