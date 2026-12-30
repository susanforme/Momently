package app.momently.data.servers

import app.momently.media.ServerProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.ByteString.Companion.encodeUtf8

/** Local secure storage. Only an absent entry returns null. Failures never expose backend diagnostics. */
interface TokenVault {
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

internal class BoundVault(create: () -> VaultStore) : TokenVault {
    private val backend by lazy(create)

    private suspend fun <T> access(profile: ServerProfile, action: VaultStore.(String) -> T): T =
        withContext(Dispatchers.IO) {
            storageLock.withLock {
                try {
                    backend.action(profile.vaultKey())
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    // Includes native library loading errors on systems without a supported keyring.
                    throw IllegalStateException("Secure storage unavailable")
                }
            }
        }

    override suspend fun read(profile: ServerProfile): String? = access(profile) { key ->
        val value = read(key) ?: return@access null
        // Verify the origin inside the protected payload even if the backend returned a wrong entry.
        check(value.startsWith("$key:"))
        value.substring(key.length + 1).also { check(tokenFormat.matches(it)) }
    }

    override suspend fun write(profile: ServerProfile, token: String) = access(profile) { key ->
        require(tokenFormat.matches(token))
        write(key, "$key:$token")
    }

    override suspend fun delete(profile: ServerProfile) = access(profile) { key -> delete(key) }
}
