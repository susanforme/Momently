package app.momently.data.providers

import app.momently.media.*
import app.momently.data.servers.StoreSession
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpRedirect
import io.ktor.client.plugins.pluginOrNull
import io.ktor.client.request.*
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.*
import io.ktor.utils.io.readRemaining
import kotlin.io.encoding.Base64
import kotlin.math.ceil
import kotlin.time.TimeSource
import kotlinx.coroutines.*
import kotlinx.io.readByteArray
import kotlinx.serialization.json.*

private const val API = "https://api.steampowered.com"
private const val WINDOW_MS = 180_000L
private val challenge = Regex("""https://s[.]team/q/[1-9][0-9]{0,3}/([1-9][0-9]{0,19})""")
private val tokenFormat = Regex("""[A-Za-z0-9_-]+[.]([A-Za-z0-9_-]+)[.][A-Za-z0-9_-]+""")

private suspend fun HttpResponse.steamBody(limit: Int): String {
    val result = headers["X-EResult"]
    when {
        status.value in listOf(429, 503) || result in listOf("25", "84") -> throw ProviderBusyException()
        status.value in listOf(401, 403) || (result != null && result != "1") -> throw ProviderAccessException()
        status != HttpStatusCode.OK -> throw StoreSignInUnavailableException()
    }
    check(contentType()?.withoutParameters() == ContentType.Application.Json)
    contentLength()?.let { check(it in 1L..limit.toLong()) }
    val bytes = bodyAsChannel().readRemaining(limit + 1L).readByteArray()
    check(bytes.size in 1..limit)
    return bytes.decodeToString(throwOnInvalidSequence = true)
}

private suspend fun HttpClient.authenticate(method: String, arguments: JsonObject): JsonObject {
    val body = preparePost("$API/IAuthenticationService/$method/v1/") {
        header(HttpHeaders.UserAgent, "Momently/0.1")
        header(HttpHeaders.CacheControl, "no-store")
        setBody(FormDataContent(parametersOf("input_json", arguments.toString())))
    }.execute { it.steamBody(64 * 1024) }
    return Json.parseToJsonElement(body).jsonObject.getValue("response").jsonObject
}

private fun clientId(value: String): String {
    require(value.toULongOrNull()?.toString() == value && value != "0")
    return value
}

private suspend fun HttpClient.awaitApproval(showQr: (String) -> Unit): String {
    val start = authenticate("BeginAuthSessionViaQR", buildJsonObject {
        put("website_id", "Unknown")
        putJsonObject("device_details") {
            put("device_friendly_name", "Momently")
            put("platform_type", 2) // WebBrowser, no Steam client credentials or device identifier.
        }
    })
    var id = clientId(start.field("client_id"))
    val request = start.field("request_id")
    require(request.matches(Regex("[A-Za-z0-9+/=_-]{8,512}")))
    val interval = start.field("interval").toDouble()
    require(interval > 0.0 && interval <= 60.0)
    val period = ceil(interval * 1000).toLong().coerceAtLeast(1_000L)
    val started = TimeSource.Monotonic.markNow()
    fun display(url: String) {
        require(challenge.matchEntire(url)?.groupValues?.get(1) == id)
        showQr(url)
    }
    currentCoroutineContext().ensureActive()
    display(start.field("challenge_url"))
    repeat((WINDOW_MS / period).toInt()) {
        delay(period)
        if (started.elapsedNow().inWholeMilliseconds >= WINDOW_MS) throw StoreSignInUnavailableException()
        val reply = authenticate("PollAuthSessionStatus", buildJsonObject {
            put("client_id", id)
            put("request_id", request)
        })
        currentCoroutineContext().ensureActive()
        if (started.elapsedNow().inWholeMilliseconds >= WINDOW_MS) throw StoreSignInUnavailableException()
        if (reply.field("agreement_session_url").isNotEmpty()) throw StoreSignInUnavailableException()
        reply.field("access_token").takeIf(String::isNotBlank)?.let { return it }
        // Session renewal and browser cookies are deliberately outside this one-shot import.
        if ("refresh_token" in reply) throw StoreSignInUnavailableException()
        reply.field("new_client_id").takeIf(String::isNotBlank)?.let { id = clientId(it) }
        reply.field("new_challenge_url").takeIf(String::isNotBlank)?.let(::display)
    }
    throw StoreSignInUnavailableException()
}

// Steam authorizes the request. The returned subject selects the account, never a form field.
private fun approvedSession(access: String): StoreSession {
    require(access.length in 16..8192)
    val encoded = requireNotNull(tokenFormat.matchEntire(access)).groupValues[1]
    val payload = Base64.UrlSafe.decode(encoded.padEnd((encoded.length + 3) / 4 * 4, '='))
    val claims = Json.parseToJsonElement(payload.decodeToString()).jsonObject
    val account = claims.field("sub")
    require(account.matches(Regex("[0-9]{17}")))
    return StoreSession(account, access, claims.field("exp").toLongOrNull() ?: 0L)
}

internal suspend fun syncSteam(
    client: HttpClient, session: StoreSession, language: String = "en",
): StoreBatch = steamRequest(client) {
    val account = session.account
    require(approvedSession(session.access).account == account)
    val text = client.prepareGet("$API/IPlayerService/GetOwnedGames/v1/") {
        header(HttpHeaders.UserAgent, "Momently/0.1")
        header(HttpHeaders.CacheControl, "no-store")
        parameter("access_token", session.access)
        parameter("steamid", account)
        parameter("include_appinfo", "true")
        parameter("language", steamLanguage(language))
        parameter("include_played_free_games", "true")
        parameter("format", "json")
    }.execute { it.steamBody(16 * 1024 * 1024) }
    withContext(Dispatchers.Default) {
        require(text.trimStart().startsWith('{'))
        parseStoreFile(GameStore.STEAM, account, text)
    }
}

/** This client must have redirects and HTTP logging disabled. Never propagate credentialed URLs. */
private suspend fun <T> steamRequest(client: HttpClient, block: suspend () -> T): T = try {
    check(client.pluginOrNull(HttpRedirect) == null)
    currentCoroutineContext().ensureActive()
    block()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (denied: ProviderAccessException) {
    throw denied
} catch (busy: ProviderBusyException) {
    throw busy
} catch (hidden: StoreHiddenException) {
    throw hidden
} catch (_: Exception) {
    throw StoreSignInUnavailableException()
}

internal suspend fun steamSignIn(
    client: HttpClient, save: suspend (StoreSession) -> Unit = {}, language: String = "en", showQr: (String) -> Unit,
): StoreBatch {
    val session = steamRequest(client) { approvedSession(client.awaitApproval(showQr)) }
    val batch = syncSteam(client, session, language)
    save(session)
    return batch
}
