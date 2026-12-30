package app.momently.data.servers

import app.momently.media.GameStore
import app.momently.media.ServerProfile
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.ByteString.Companion.encodeUtf8

/** Short-lived access only. Never use a generated toString containing credentials. */
class StoreSession(val account: String, val access: String, val expiresAt: Long)

/** Local secure storage. Only an absent entry returns null. Failures never expose backend diagnostics. */
interface TokenVault {
    suspend fun storeSession(store: GameStore): StoreSession? = null
    suspend fun saveStoreSession(store: GameStore, session: StoreSession): Unit = error("Secure storage unavailable")
    suspend fun removeStoreSession(store: GameStore): Unit = error("Secure storage unavailable")
    /** Invalidate only the exact authorization used by a failed request. */
    suspend fun removeStoreSessionIfCurrent(store: GameStore, session: StoreSession): Unit =
        error("Secure storage unavailable")
    suspend fun steamLogin(): Pair<String, String>? = null
    suspend fun saveSteamLogin(account: String, secret: String): Unit = error("Secure storage unavailable")
    suspend fun removeSteamLogin(): Unit = error("Secure storage unavailable")
    suspend fun tmdbToken(): String? = null
    suspend fun saveTmdbToken(token: String): Unit = error("Secure storage unavailable")
    suspend fun removeTmdbToken(): Unit = error("Secure storage unavailable")
    suspend fun read(profile: ServerProfile): String?
    suspend fun write(profile: ServerProfile, token: String)
    suspend fun delete(profile: ServerProfile)
}

internal const val VAULT_SERVICE = "app.momently.servers.v1"
internal const val MAX_SECRET_BYTES = 64 + 1 + 1024

internal interface VaultStore {
    fun read(key: String): String?
    fun write(key: String, value: String)
    fun delete(key: String)
}

internal val storageLock = Mutex()
private val tokenFormat = Regex("[A-Za-z0-9._~+/=-]{1,1024}")

// Keep exact address (including proxy path) and account details out of keyring labels.
private fun ServerProfile.vaultKey(): String = buildString {
    append(VAULT_SERVICE)
    for (part in listOf(id, kind.name, baseUrl, serverId, userId, username)) {
        require(part.isNotBlank())
        append(part.length).append(':').append(part)
    }
}.encodeUtf8().sha256().hex()

private fun GameStore.sessionKey() = "app.momently.store.$name.access.v1".encodeUtf8().sha256().hex()

private fun StoreSession.validate(store: GameStore) {
    require(account.matches(when (store) {
        GameStore.STEAM -> Regex("[0-9]{17}")
        GameStore.EPIC -> Regex("[a-fA-F0-9]{32}")
    }))
    require(access.length in 1..16_384 && access.all { it in '!'..'~' })
}

// The first part is the commit record. The other parts are immutable and bound to
// the complete payload, so a failed replacement cannot mix credentials or expose a prefix.
private const val FIRST_PART = 896
private const val NEXT_PART = MAX_SECRET_BYTES - 65

private class SessionRecord(key: String, val head: String) {
    private val fields = head.split(':', limit = 6)
    private val digest = fields[1]
    val expiresAt = fields[3].toLong()
    private val length = fields[4].toInt()

    init {
        check(fields[0] == key && digest.matches(Regex("[0-9a-f]{64}")))
        check(length in 1..16_384 && fields[5].length == minOf(length, FIRST_PART))
    }

    val parts = (FIRST_PART until length step NEXT_PART).map { offset ->
        "$key:$digest:$offset".encodeUtf8().sha256().hex()
    }

    fun load(storage: VaultStore): StoreSession {
        val access = buildString {
            append(fields[5])
            for (part in parts) {
                val chunk = checkNotNull(storage.read(part))
                check(chunk.startsWith("$part:"))
                append(chunk.substringAfter(':'))
            }
        }
        val value = StoreSession(fields[2], access, expiresAt)
        check(access.length == length && encode(fields[0], value) == head)
        return value
    }

    companion object {
        fun encode(key: String, session: StoreSession): String {
            val info = "${session.account}:${session.expiresAt}:${session.access.length}"
            val digest = "$key:$info:${session.access}".encodeUtf8().sha256().hex()
            return "$key:$digest:$info:${session.access.take(FIRST_PART)}"
        }
    }
}

internal class BoundVault(private val now: () -> Long, create: () -> VaultStore) : TokenVault {
    constructor(create: () -> VaultStore) : this({ Clock.System.now().epochSeconds }, create)

    private val backend by lazy(create)

    private suspend fun <T> access(key: () -> String, action: VaultStore.(String) -> T): T =
        withContext(Dispatchers.IO) {
            storageLock.withLock {
                try {
                    backend.action(key())
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    // Includes native library loading errors on systems without a supported keyring.
                    throw IllegalStateException("Secure storage unavailable")
                }
            }
        }

    private fun VaultStore.clearSession(key: String, record: SessionRecord) {
        delete(key)
        record.parts.forEach { delete(it) }
    }

    override suspend fun storeSession(store: GameStore) = access(store::sessionKey) { key ->
        val record = SessionRecord(key, read(key) ?: return@access null)
        if (record.expiresAt <= now()) {
            clearSession(key, record)
            return@access null
        }
        record.load(this).also { it.validate(store) }
    }

    override suspend fun saveStoreSession(store: GameStore, session: StoreSession): Unit = access(store::sessionKey) { key ->
        session.validate(store)
        require(session.expiresAt > now())
        val previous = read(key)?.let { SessionRecord(key, it) }
        val next = SessionRecord(key, SessionRecord.encode(key, session))
        if (previous?.head == next.head) return@access
        val staged = mutableListOf<String>()
        var publishing = false
        try {
            next.parts.forEachIndexed { index, part ->
                val offset = FIRST_PART + index * NEXT_PART
                staged.add(part)
                write(part, "$part:" + session.access.substring(offset, minOf(session.access.length, offset + NEXT_PART)))
            }
            publishing = true
            write(key, next.head)
        } catch (failure: Throwable) {
            // Some native stores perform a read-back after committing a write.
            if (publishing) runCatching { if (previous == null) delete(key) else write(key, previous.head) }
            staged.forEach { runCatching { delete(it) } }
            throw failure
        }
        previous?.parts?.forEach { delete(it) }
    }

    override suspend fun removeStoreSession(store: GameStore): Unit = access(store::sessionKey) { key ->
        val record = SessionRecord(key, read(key) ?: return@access)
        clearSession(key, record)
    }

    override suspend fun removeStoreSessionIfCurrent(store: GameStore, session: StoreSession): Unit =
        access(store::sessionKey) { key ->
            val head = read(key) ?: return@access
            // The head binds the account, expiry and every fragment to this store.
            if (head == SessionRecord.encode(key, session)) clearSession(key, SessionRecord(key, head))
        }

    private fun steamKey() = "app.momently.steam.api.steampowered.com.v1".encodeUtf8().sha256().hex()
    private val steamFormat = Regex("[0-9]{17}:[A-Fa-f0-9]{32}")

    override suspend fun steamLogin() = access(::steamKey) { key ->
        val stored = read(key) ?: return@access null
        check(stored.startsWith("$key:"))
        val value = stored.substringAfter(':')
        check(steamFormat.matches(value))
        value.substringBefore(':') to value.substringAfter(':')
    }

    override suspend fun saveSteamLogin(account: String, secret: String) = access(::steamKey) { key ->
        require(steamFormat.matches("$account:$secret"))
        write(key, "$key:$account:$secret")
    }

    override suspend fun removeSteamLogin() = access(::steamKey) { key -> delete(key) }

    private fun tmdbKey() = "app.momently.tmdb.api.themoviedb.org.v1".encodeUtf8().sha256().hex()
    private val tmdbFormat = Regex("[A-Za-z0-9._~-]{32,1024}")

    override suspend fun tmdbToken() = access(::tmdbKey) { key ->
        val stored = read(key) ?: return@access null
        check(stored.startsWith("$key:"))
        stored.substringAfter(':').also { check(tmdbFormat.matches(it)) }
    }

    override suspend fun saveTmdbToken(token: String) = access(::tmdbKey) { key ->
        require(tmdbFormat.matches(token))
        write(key, "$key:$token")
    }

    override suspend fun removeTmdbToken() = access(::tmdbKey) { key -> delete(key) }

    override suspend fun read(profile: ServerProfile): String? = access(profile::vaultKey) { key ->
        val value = read(key) ?: return@access null
        // Verify the origin inside the protected payload even if the backend returned a wrong entry.
        check(value.startsWith("$key:"))
        value.substring(key.length + 1).also { check(tokenFormat.matches(it)) }
    }

    override suspend fun write(profile: ServerProfile, token: String) = access(profile::vaultKey) { key ->
        require(tokenFormat.matches(token))
        write(key, "$key:$token")
    }

    override suspend fun delete(profile: ServerProfile) = access(profile::vaultKey) { key -> delete(key) }
}
