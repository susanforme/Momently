package app.momently.data.vault

import app.momently.media.BackupProtection
import app.momently.media.MAX_BACKUP_BYTES
import app.momently.media.VaultLocked
import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.CryptographySystem
import dev.whyoleg.cryptography.algorithms.AES
import dev.whyoleg.cryptography.algorithms.PBKDF2
import dev.whyoleg.cryptography.algorithms.SHA256
import dev.whyoleg.cryptography.BinarySize.Companion.bytes
import dev.whyoleg.cryptography.operations.AuthenticatedCipher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.io.encoding.Base64

internal fun randomSalt(): ByteArray = CryptographySystem.getDefaultRandom().nextBytes(16)

internal class Protection private constructor(private val cipher: AuthenticatedCipher?) {
    companion object {
        val plain = Protection(null)

        suspend fun derive(password: String, salt: ByteArray): Protection {
            require(password.length in 10..256 && '\u0000' !in password && salt.size == 16)
            val provider = CryptographyProvider.Default
            val derivation = provider.get(PBKDF2).secretDerivation(SHA256, 600_000, 32.bytes, salt)
            val input = password.encodeToByteArray(throwOnInvalidSequence = true)
            val raw = try { derivation.deriveSecretToByteArray(input) } finally { input.fill(0) }
            return try {
                Protection(provider.get(AES.GCM).keyDecoder().decodeFromByteArray(AES.Key.Format.RAW, raw.copyOf()).cipher())
            } finally {
                raw.fill(0)
            }
        }
    }

    suspend fun seal(bytes: ByteArray, purpose: String): ByteArray =
        cipher?.encrypt(bytes, purpose.encodeToByteArray()) ?: bytes

    // During a full restore the SQLite transaction must stay on its IO worker.
    fun openBlocking(bytes: ByteArray, purpose: String): ByteArray =
        cipher?.decryptBlocking(bytes, purpose.encodeToByteArray()) ?: bytes

    suspend fun open(bytes: ByteArray, purpose: String): ByteArray = try {
        cipher?.decrypt(bytes, purpose.encodeToByteArray()) ?: bytes
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        throw VaultLocked()
    }
}

private const val FORMAT = "Momently.Encrypted.1"

@Serializable
private class Envelope(val format: String, val salt: String, val ciphertext: String)

internal object BackupCipher : BackupProtection {
    // Our envelope always begins with the format property. A film title can also equal FORMAT.
    private val prefix = Regex("""^\s*\{\s*"format"\s*:\s*"${Regex.escape(FORMAT)}"\s*,""")
    override fun encrypted(text: String): Boolean = prefix.containsMatchIn(text.take(256))

    override suspend fun encrypt(text: String, password: String) = withContext(Dispatchers.Default) {
        val bytes = text.encodeToByteArray()
        require(bytes.size in 1..MAX_BACKUP_BYTES)
        val salt = randomSalt()
        val sealed = Protection.derive(password, salt).seal(bytes, FORMAT)
        Json.encodeToString(Envelope.serializer(), Envelope(FORMAT, Base64.encode(salt), Base64.encode(sealed)))
            .also { require(it.length <= MAX_BACKUP_BYTES) }
    }

    override suspend fun decrypt(text: String, password: String) = withContext(Dispatchers.Default) {
        require(text.length <= MAX_BACKUP_BYTES)
        val envelope = Json.decodeFromString(Envelope.serializer(), text)
        require(envelope.format == FORMAT && envelope.salt.length == 24)
        Protection.derive(password, Base64.decode(envelope.salt))
            .open(Base64.decode(envelope.ciphertext), FORMAT).decodeToString(throwOnInvalidSequence = true)
    }
}
