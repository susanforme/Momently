package app.momently.data.vault

import app.momently.data.servers.VaultStore as CredentialStore
import app.momently.data.servers.storageLock
import app.momently.media.VaultUnavailable
import dev.whyoleg.cryptography.CryptographySystem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.ByteString.Companion.encodeUtf8

internal interface ScheduleKey {
    suspend fun getOrCreate(id: String): String
    suspend fun delete(id: String)
}

private const val DOMAIN = "app.momently.backup-schedule.v1"
private val secretFormat = Regex("[0-9a-f]{64}")

internal class DeviceScheduleKey(create: () -> CredentialStore) : ScheduleKey {
    private val backend by lazy(create)

    private suspend fun <T> access(id: String, action: CredentialStore.(String) -> T): T =
        withContext(Dispatchers.IO) {
            storageLock.withLock {
                try {
                    require(id.isNotBlank() && id.length <= 8192)
                    val key = "$DOMAIN:${id.length}:$id".encodeUtf8().sha256().hex()
                    backend.action(key)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    // A missing native library or locked keychain must not trigger a file fallback.
                    throw VaultUnavailable()
                }
            }
        }

    override suspend fun getOrCreate(id: String): String = access(id) { key ->
        val prefix = "$DOMAIN:$key:"
        val existing = read(key)
        if (existing != null) {
            check(existing.startsWith(prefix))
            return@access existing.substring(prefix.length).also { check(secretFormat.matches(it)) }
        }

        val bytes = CryptographySystem.getDefaultRandom().nextBytes(32)
        val secret = try { bytes.toHexString() } finally { bytes.fill(0) }
        write(key, prefix + secret)
        check(read(key) == prefix + secret)
        secret
    }

    override suspend fun delete(id: String) = access(id) { key ->
        delete(key)
        check(read(key) == null)
    }
}
