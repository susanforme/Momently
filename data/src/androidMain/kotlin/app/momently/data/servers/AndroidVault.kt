package app.momently.data.servers

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

fun platformVault(context: Context): TokenVault {
    val app = context.applicationContext
    return BoundVault { AndroidVault(app.noBackupFilesDir) }
}

private const val STORE = "AndroidKeyStore"
private const val IV_SIZE = 12
private const val TAG_BITS = 128

internal class AndroidVault(private val directory: File) : VaultStore {
    private val keys = KeyStore.getInstance(STORE).apply { load(null) }
    private fun alias(key: String) = "$VAULT_SERVICE.$key"
    private fun file(key: String) = AtomicFile(File(directory, alias(key)))

    private fun createKey(key: String): SecretKey {
        val spec = KeyGenParameterSpec.Builder(
            alias(key), KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        ).setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE)
            .apply { init(spec) }.generateKey()
    }

    override fun read(key: String): String? {
        val target = file(key)
        val input = try {
            target.openRead()
        } catch (missing: FileNotFoundException) {
            if (target.baseFile.exists() || keys.containsAlias(alias(key))) throw missing
            return null
        }
        val bytes = input.use {
            val size = it.channel.size()
            check(size in (IV_SIZE + TAG_BITS / 8 + 1).toLong()..(IV_SIZE + TAG_BITS / 8 + MAX_SECRET_BYTES).toLong())
            java.io.DataInputStream(it).run { ByteArray(size.toInt()).also { bytes -> readFully(bytes) } }
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val secretKey = checkNotNull(keys.getKey(alias(key), null) as? SecretKey)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(TAG_BITS, bytes, 0, IV_SIZE))
        cipher.updateAAD(key.encodeToByteArray())
        val decoded = cipher.doFinal(bytes, IV_SIZE, bytes.size - IV_SIZE)
        return try {
            decoded.decodeToString(throwOnInvalidSequence = true)
        } finally {
            decoded.fill(0)
        }
    }

    override fun write(key: String, value: String) {
        val secretKey = keys.getKey(alias(key), null) as? SecretKey ?: createKey(key)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        check(cipher.iv.size == IV_SIZE)
        cipher.updateAAD(key.encodeToByteArray())
        val raw = value.encodeToByteArray()
        val ciphertext = try { cipher.doFinal(raw) } finally { raw.fill(0) }
        val target = file(key)
        val output = target.startWrite()
        try {
            output.write(cipher.iv)
            output.write(ciphertext)
            target.finishWrite(output)
        } catch (failure: Exception) {
            target.failWrite(output)
            throw failure
        }
        check(read(key) == value)
    }

    override fun delete(key: String) {
        val target = file(key)
        keys.deleteEntry(alias(key))
        target.delete()
        check(!target.baseFile.exists() && !keys.containsAlias(alias(key)))
    }
}
