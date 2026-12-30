package app.momently.data.vault

import app.momently.data.privateHttpClient
import app.momently.media.VaultChanged
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.*
import io.ktor.http.content.TextContent
import io.ktor.utils.io.readRemaining
import kotlin.io.encoding.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.io.readByteArray
import kotlinx.serialization.json.*

private const val BLOCK_LIMIT = 512 * 1024
private val objectPath = Regex("(?:objects|versions)/[a-f0-9]{64}")
private val repoName = Regex("[A-Za-z0-9](?:[A-Za-z0-9-]{0,37}[A-Za-z0-9])?/[A-Za-z0-9_.-]{1,100}")
private val blobId = Regex("[a-f0-9]{40}(?:[a-f0-9]{24})?")
private val strongTag = Regex("\"[!#-~]{1,512}\"")

// The client contains no account-specific state. Only an individual request receives credentials.
private val remoteClient by lazy {
    privateHttpClient {
        followRedirects = false
        expectSuccess = false
        install(HttpTimeout) {
            requestTimeoutMillis = 45_000
            connectTimeoutMillis = 10_000
            socketTimeoutMillis = 20_000
        }
    }
}

internal fun remoteVaultStore(
    github: Boolean,
    location: String,
    username: String,
    token: String,
): VaultStore = remoteVaultStore(github, location, username, token, remoteClient)

internal fun remoteVaultStore(
    github: Boolean,
    location: String,
    username: String,
    token: String,
    client: HttpClient,
): VaultStore = guarded {
    require(token.length in 1..4096 && token.isNotBlank() && token.none { it.isISOControl() })
    val address = location.trim()
    require(address.length in 1..2048)
    if (github) {
        require(repoName.matches(address) && address.substringAfter('/') !in setOf(".", ".."))
        require(token.all { it in '!'..'~' })
        GithubStore(RemoteHttp(client, "Bearer $token", github = true), address)
    } else {
        require(username.isNotBlank() && username.length <= 512 && username.none { it.isISOControl() || it == ':' })
        val auth = Base64.encode("$username:$token".encodeToByteArray())
        DavStore(RemoteHttp(client, "Basic $auth", github = false), davRoot(address))
    }
}

// Do not carry response bodies, request URLs or platform diagnostics across the storage boundary.
private inline fun <T> guarded(block: () -> T): T = try {
    block()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (stale: VaultChanged) {
    throw stale
} catch (_: Exception) {
    error("Remote vault unavailable")
}

private class Reply(val status: Int, val bytes: ByteArray, val etag: String?) {
    fun text(): String = bytes.decodeToString(throwOnInvalidSequence = true)
    fun json(): JsonObject {
        check(status == 200)
        return Json.parseToJsonElement(text()).jsonObject
    }
}

private class RemoteHttp(private val client: HttpClient, private val auth: String, private val github: Boolean) {
    suspend fun request(
        url: String,
        verb: HttpMethod = HttpMethod.Get,
        limit: Int = 0,
        configure: HttpRequestBuilder.() -> Unit = {},
    ): Reply = client.prepareRequest(url) {
        method = verb
        header(HttpHeaders.Authorization, auth)
        header(HttpHeaders.UserAgent, "Momently/0.1")
        header(HttpHeaders.CacheControl, "no-cache, no-store")
        header(HttpHeaders.AcceptEncoding, "identity")
        if (github) {
            header(HttpHeaders.Accept, "application/vnd.github+json")
            header("X-GitHub-Api-Version", "2026-03-10")
        }
        configure()
    }.execute { response ->
        val status = response.status.value
        check(status !in 300..399)
        val bytes = if (limit > 0 && status in 200..299) {
            val size = response.contentLength()
            if (size != null) check(size in 1L..limit.toLong())
            response.bodyAsChannel().readRemaining(limit.toLong() + 1).readByteArray().also {
                check(it.size in 1..limit && (size == null || it.size.toLong() == size))
            }
        } else byteArrayOf()
        Reply(status, bytes, response.headers.getAll(HttpHeaders.ETag)?.singleOrNull())
    }
}

private class Snapshot(val bytes: ByteArray, val tag: String?)

private abstract class RemoteStore : VaultStore {
    protected abstract suspend fun get(path: String): Snapshot?
    protected abstract suspend fun put(path: String, bytes: ByteArray, previous: Snapshot?)

    private fun checkPath(path: String) {
        require(path == "head" || path == "sync" || path == "images" || path == "config" || objectPath.matches(path))
    }

    override suspend fun read(path: String): ByteArray? = guarded {
        checkPath(path)
        get(path)?.bytes
    }

    override suspend fun write(path: String, bytes: ByteArray, expected: ByteArray?) = guarded {
        checkPath(path)
        require(bytes.size in 1..BLOCK_LIMIT)
        // A fresh read provides the conditional validator. Never reuse a validator from an earlier preview.
        val previous = get(path)
        if (!expected.contentEquals(previous?.bytes)) throw VaultChanged()
        if (previous != null && path != "head" && path != "sync" && path != "images") throw VaultChanged()
        put(path, bytes, previous)
    }
}

private fun JsonObject.string(key: String): String =
    getValue(key).jsonPrimitive.let { check(it.isString); it.content }

private class GithubStore(private val http: RemoteHttp, private val repo: String) : RemoteStore() {
    private val root = "https://api.github.com/repos/$repo"
    private val contents = "$root/contents"
    private val lock = Mutex()
    private var pinnedBranch: String? = null

    private suspend fun branch(): String {
        val metadata = http.request(root, limit = 128 * 1024).json()
        check(metadata["private"] == JsonPrimitive(true) && metadata.string("full_name").equals(repo, true))
        // Enterprise internal repositories can be visible to the entire organization.
        if ("visibility" in metadata) check(metadata.string("visibility") == "private")
        val current = metadata.string("default_branch")
        check(current.isNotBlank() && current.length <= 255 && current.none { it.isISOControl() })
        lock.withLock {
            if (pinnedBranch != null && pinnedBranch != current) throw VaultChanged()
            pinnedBranch = current
        }
        return current
    }

    override suspend fun get(path: String): Snapshot? = fetch(path, branch())

    private suspend fun fetch(path: String, ref: String): Snapshot? {
        val reply = http.request("$contents/momently/$path", limit = 1024 * 1024) { parameter("ref", ref) }
        if (reply.status == 404) {
            // A fine-grained token can have Metadata access but no Contents permission.
            // Require an initialized, readable default branch before treating a file as missing.
            check(http.request(contents) { parameter("ref", ref) }.status == 200)
            return null
        }
        val file = reply.json()
        check(file.string("type") == "file" && file.string("path") == "momently/$path")
        check(file.string("encoding") == "base64")
        val sha = file.string("sha").also { check(blobId.matches(it)) }
        val bytes = Base64.decode(file.string("content").replace("\n", "").replace("\r", ""))
        check(bytes.size in 1..BLOCK_LIMIT && bytes.size == file.getValue("size").jsonPrimitive.int)
        return Snapshot(bytes, sha)
    }

    override suspend fun put(path: String, bytes: ByteArray, previous: Snapshot?) {
        val ref = branch()
        val body = buildJsonObject {
            put("message", "Store Momently backup data")
            put("content", Base64.encode(bytes))
            put("branch", ref)
            if (previous != null) put("sha", checkNotNull(previous.tag))
        }
        val reply = http.request("$contents/momently/$path", HttpMethod.Put) {
            setBody(TextContent(body.toString(), ContentType.Application.Json))
        }
        if (reply.status == 409 || reply.status == 412) throw VaultChanged()
        // An omitted SHA when a concurrent creator won the race can also yield 422.
        if (reply.status == 422 && !previous?.bytes.contentEquals(fetch(path, ref)?.bytes)) throw VaultChanged()
        check(reply.status == if (previous == null) 201 else 200)
    }
}

internal fun davRoot(location: String): String {
    val match = Regex("https://([A-Za-z0-9.-]+)(?::([0-9]{1,5}))?(/[^?#]*)?").matchEntire(location)
    requireNotNull(match)
    val host = match.groupValues[1].lowercase()
    val label = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")
    val labels = host.split('.')
    require(host.length <= 253 && labels.all { label.matches(it) })
    if (labels.last().all { it in '0'..'9' }) {
        require(labels.size == 4 && labels.all { (it.toIntOrNull() ?: -1) in 0..255 && it.toInt().toString() == it })
    }
    val port = match.groupValues[2].ifEmpty { "443" }.toInt()
    require(port in 1..65535)
    val folder = match.groupValues[3].removeSuffix("/")
    val path = if (folder.isEmpty()) "" else folder.drop(1).split('/').joinToString("/", postfix = "/") { part ->
        val decoded = part.decodeURLPart()
        require(decoded.isNotBlank() && decoded != "." && decoded != "..")
        require(decoded.none { it.isISOControl() || it in "/\\?#%" })
        decoded.encodeURLPathPart()
    }
    return "https://$host" + (if (port == 443) "" else ":$port") + "/$path"
}

private class DavStore(private val http: RemoteHttp, private val root: String) : RemoteStore() {
    override suspend fun get(path: String): Snapshot? {
        val reply = http.request(root + path, limit = BLOCK_LIMIT)
        if (reply.status == 404) {
            verifyRoot()
            return null
        }
        check(reply.status == 200)
        return Snapshot(reply.bytes, reply.etag)
    }

    private suspend fun verifyRoot() {
        val reply = http.request(root, HttpMethod("PROPFIND"), limit = 64 * 1024) {
            header("Depth", "0")
            setBody(TextContent(
                """<d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/></d:prop></d:propfind>""",
                ContentType.Application.Xml,
            ))
        }
        check(reply.status == 207)
        // One requested property, no XML entity expansion and no following server-supplied hrefs.
        val xml = reply.text()
        check("<!" !in xml && Regex("<(?:[\\w.-]+:)?collection[\\s/>]").containsMatchIn(xml))
        check(Regex("""<(?:[\w.-]+:)?response[\s>]""").findAll(xml).singleOrNull() != null)
        val status = Regex("""HTTP/\d(?:\.\d)? (\d{3})(?:\s|<)""").findAll(xml).singleOrNull()
        check(status?.groupValues?.get(1) == "200")
    }

    override suspend fun put(path: String, bytes: ByteArray, previous: Snapshot?) {
        if (previous == null && '/' in path) {
            val collection = root + path.substringBefore('/') + "/"
            // RFC 4918: 405 if the collection already exists. Never create the user-specified root.
            val mkdir = http.request(collection, HttpMethod("MKCOL"))
            check(mkdir.status == 201 || mkdir.status == 405)
        }
        val reply = http.request(root + path, HttpMethod.Put) {
            if (previous == null) header(HttpHeaders.IfNoneMatch, "*")
            else header(HttpHeaders.IfMatch, checkNotNull(previous.tag?.takeIf(strongTag::matches)))
            contentType(ContentType.Application.OctetStream)
            setBody(bytes)
        }
        if (reply.status == 412 || reply.status == 409) throw VaultChanged()
        check(if (previous == null) reply.status == 201 else reply.status == 204 || reply.status == 200)
    }
}
