package app.momently.data.providers

import app.momently.media.ProviderAccessException
import app.momently.media.StoreSignInCancelledException
import app.momently.media.StoreSignInUnavailableException
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val PORT = 47631
private const val PATH = "/epic/callback"
internal const val EPIC_CALLBACK = "http://127.0.0.1:$PORT$PATH"

internal suspend fun authorizeEpic(clientId: String): String =
    EpicAuthorization { address ->
        val desktop = java.awt.Desktop.getDesktop()
        if (!desktop.isSupported(java.awt.Desktop.Action.BROWSE)) throw StoreSignInUnavailableException()
        desktop.browse(address)
    }.authorize(clientId)

/** Bind before opening the browser. Each attempt owns a new listener and a fresh nonce. */
internal class EpicAuthorization(
    private val port: Int = PORT,
    private val timeoutMillis: Long = 300_000,
    private val browse: (URI) -> Unit,
) {
    suspend fun authorize(clientId: String): String = withContext(Dispatchers.IO) {
        try {
            require(clientId.matches(Regex("[A-Za-z0-9._~-]{1,256}")))
            withTimeoutOrNull(timeoutMillis) {
                ServerSocket().use { server ->
                    // POSIX needs reuse after TIME_WAIT. On Windows retain exclusive binding.
                    server.reuseAddress = !System.getProperty("os.name").startsWith("Windows")
                    server.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 4)
                    server.soTimeout = 200
                    val host = "127.0.0.1:" + server.localPort
                    val callback = URLEncoder.encode("http://$host$PATH", Charsets.UTF_8)
                    val state = Base64.getUrlEncoder().withoutPadding()
                        .encodeToString(ByteArray(32).also { SecureRandom().nextBytes(it) })
                    currentCoroutineContext().ensureActive()
                    browse(URI("https://www.epicgames.com/id/authorize?client_id=$clientId" +
                        "&response_type=code&scope=basic_profile&redirect_uri=$callback&state=$state"))
                    receive(server, host, state)
                }
            } ?: throw ProviderAccessException()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (denied: StoreSignInCancelledException) {
            throw denied
        } catch (rejected: ProviderAccessException) {
            throw rejected
        } catch (_: Exception) {
            // Desktop and URL exceptions can include the full authorization URL.
            throw StoreSignInUnavailableException()
        }
    }

    private suspend fun receive(server: ServerSocket, host: String, state: String): String {
        while (true) {
            currentCoroutineContext().ensureActive()
            val client = try { server.accept() } catch (_: SocketTimeoutException) { continue }
            client.use {
                val query = try {
                    client.callback(host, state)
                } catch (_: IOException) {
                    null
                } catch (_: IllegalArgumentException) {
                    null
                }
                currentCoroutineContext().ensureActive()
                if (query != null) server.close()
                try { client.respond(query != null) } catch (_: IOException) { /* Tab closed during reply. */ }
                if (query != null) {
                    if (query["error"] == "access_denied") throw StoreSignInCancelledException()
                    return query["code"] ?: throw ProviderAccessException()
                }
            }
        }
    }

    // Only accept a bounded, origin-form browser GET. Invalid requests do not consume the login.
    private suspend fun Socket.callback(host: String, state: String): Map<String, String> {
        require(inetAddress.isLoopbackAddress)
        soTimeout = 250
        val context = currentCoroutineContext()
        val input = getInputStream().buffered()
        val start = System.nanoTime()
        var remaining = 16 * 1024
        fun line(): String = buildString {
            while (true) {
                context.ensureActive()
                require(remaining-- > 0 && System.nanoTime() - start < 2_000_000_000L)
                val byte = input.read()
                if (byte == 13) {
                    require(input.read() == 10)
                    break
                }
                require(byte in 32..126)
                append(byte.toChar())
            }
        }
        val parts = line().split(' ')
        require(parts.size == 3 && parts[0] == "GET" && parts[2] == "HTTP/1.1")
        val target = parts[1]
        require(target.startsWith("$PATH?") && '#' !in target)
        var matched = false
        while (true) {
            val header = line()
            if (header.isEmpty()) break
            val name = header.substringBefore(':')
            require(':' in header && name.isNotEmpty() && ' ' !in name)
            when (name.lowercase()) {
                "host" -> {
                    require(!matched && header.substringAfter(':').trim() == host)
                    matched = true
                }
                "content-length" -> require(header.substringAfter(':').trim() == "0")
                "transfer-encoding" -> throw IllegalArgumentException()
            }
        }
        require(matched)
        val query = mutableMapOf<String, String>()
        for (field in target.substringAfter('?').split('&')) {
            require('=' in field)
            val key = URLDecoder.decode(field.substringBefore('='), Charsets.UTF_8)
            val value = URLDecoder.decode(field.substringAfter('='), Charsets.UTF_8)
            require(key.isNotBlank() && query.put(key, value) == null)
        }
        require(query["state"] == state && (("code" in query) xor ("error" in query)))
        val value = query.getValue(if ("code" in query) "code" else "error")
        require(value.length in 1..2048 && value.all { it in '!'..'~' })
        return query
    }

    private fun Socket.respond(accepted: Boolean) {
        val chinese = Locale.getDefault().language == "zh"
        val message = when {
            accepted && chinese -> "请返回 Momently 继续。"
            accepted -> "Return to Momently to continue."
            chinese -> "请求无效。"
            else -> "Invalid request."
        }.encodeToByteArray()
        val status = if (accepted) "200 OK" else "400 Bad Request"
        val headers = "HTTP/1.1 $status\r\nConnection: close\r\nCache-Control: no-store\r\n" +
            "Content-Type: text/plain; charset=utf-8\r\nContent-Length: ${message.size}\r\n" +
            "Content-Security-Policy: default-src 'none'; frame-ancestors 'none'\r\n" +
            "Referrer-Policy: no-referrer\r\nX-Content-Type-Options: nosniff\r\n\r\n"
        getOutputStream().apply { write(headers.encodeToByteArray()); write(message); flush() }
    }
}
