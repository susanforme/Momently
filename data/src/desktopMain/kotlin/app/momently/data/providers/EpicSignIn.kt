package app.momently.data.providers

import app.momently.data.servers.StoreSession
import app.momently.media.*
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpRedirect
import io.ktor.client.plugins.pluginOrNull
import io.ktor.client.request.*
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.*
import io.ktor.utils.io.readRemaining
import kotlin.time.Clock
import kotlinx.coroutines.*
import kotlinx.io.readByteArray
import kotlinx.serialization.json.*

internal object EpicSignIn : AdditionalStoreLogin {
    override val store = GameStore.EPIC
    private val clientId get() = System.getenv("MOMENTLY_EPIC_CLIENT_ID")
    private val secret get() = System.getenv("MOMENTLY_EPIC_CLIENT_SECRET")
    override val configured get() = epicClientConfigured(clientId, secret)

    override suspend fun login(client: HttpClient, save: suspend (StoreSession) -> Unit) =
        loginEpic(client, clientId, secret, ::authorizeEpic, save)

    override suspend fun achievements(client: HttpClient, session: StoreSession, language: String) = epicRequest(client) {
        if (session.expiresAt <= Clock.System.now().epochSeconds) throw StoreSessionExpiredException()
        val owned = readEpicLibrary(client, session)
        readEpicAwards(client, session, owned.games, language)
    }

    override suspend fun sync(client: HttpClient, session: StoreSession) = epicRequest(client) {
        readEpicLibrary(client, session)
    }
}

private const val TOKEN_URL = "https://api.epicgames.dev/epic/oauth/v2/token"

internal fun epicClientConfigured(clientId: String?, secret: String?) =
    clientId != null && clientId.matches(Regex("[A-Za-z0-9_-]{1,128}")) &&
        !secret.isNullOrEmpty() && secret.length <= 1024 && secret.all { it.code in 33..126 }

internal suspend fun loginEpic(
    client: HttpClient, clientId: String?, secret: String?, authorize: suspend (String) -> String,
    save: suspend (StoreSession) -> Unit,
): StoreBatch {
    // Only client operators with an Epic grant for the library service can use this flow.
    if (clientId == null || secret == null || !epicClientConfigured(clientId, secret))
        throw StoreSignInUnavailableException()
    val session = epicRequest(client) {
        val code = authorize(clientId)
        require(code.length in 1..2048 && code.none { it.isWhitespace() || it.isISOControl() })
        val received = Clock.System.now().epochSeconds
        val token = client.preparePost(TOKEN_URL) {
            basicAuth(clientId, secret)
            header(HttpHeaders.CacheControl, "no-store")
            setBody(FormDataContent(parameters {
                append("grant_type", "authorization_code")
                append("code", code)
                append("redirect_uri", EPIC_CALLBACK)
            }))
        }.execute { it.epicJson(64 * 1024).jsonObject }
        val expires = token.field("expires_in").toLongOrNull()?.takeIf { it > 0 } ?: 0L
        StoreSession(token.field("account_id").lowercase(), token.field("access_token"),
            received + expires.coerceAtMost(86_400))
    }
    val batch = EpicSignIn.sync(client, session)
    currentCoroutineContext().ensureActive()
    save(session)
    return batch
}

private suspend fun <T> epicRequest(client: HttpClient, work: suspend () -> T): T = try {
    check(client.pluginOrNull(HttpRedirect) == null)
    withContext(Dispatchers.IO) { work() }
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (expired: StoreSessionExpiredException) {
    throw expired
} catch (missing: StoreSignInUnavailableException) {
    throw missing
} catch (closed: StoreSignInCancelledException) {
    throw closed
} catch (busy: ProviderBusyException) {
    throw busy
} catch (denied: ProviderAccessException) {
    throw denied
} catch (_: Exception) {
    // Never propagate an authorization response, browser diagnostics or a request URL.
    error("Epic request failed")
}

internal suspend fun HttpResponse.epicJson(limit: Int = 16 * 1024 * 1024): JsonElement {
    when (status.value) {
        401, 403 -> throw ProviderAccessException()
        429, 503 -> throw ProviderBusyException()
        else -> check(status == HttpStatusCode.OK)
    }
    check(contentType()?.withoutParameters() == ContentType.Application.Json)
    contentLength()?.let { require(it in 1..limit.toLong()) }
    val bytes = bodyAsChannel().readRemaining(limit + 1L).readByteArray()
    require(bytes.size in 1..limit)
    return Json.parseToJsonElement(bytes.decodeToString(throwOnInvalidSequence = true))
}
