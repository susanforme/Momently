package app.momently.data.vault

import app.momently.media.VaultLocked
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import kotlin.test.*

class BackupCipherTest {
    @Test fun protectsUnicodeRejectsWrongPasswordAndAuthenticatesEveryByte() = runBlocking {
        val input = """{"title":"秘密片名","rating":9}"""
        val password = "字体🎬 correct horse"
        val text = BackupCipher.encrypt(input, password)
        assertFalse(text.contains("秘密"))
        assertTrue(BackupCipher.encrypted(text))
        assertFalse(BackupCipher.encrypted(input))
        assertFalse(BackupCipher.encrypted("""{"format":"Momently","title":"Momently.Encrypted.1"}"""))
        assertEquals(input, BackupCipher.decrypt(text, password))
        assertNotEquals(text, BackupCipher.encrypt(input, password))
        assertFailsWith<VaultLocked> { BackupCipher.decrypt(text, password + "!") }
        val envelope = Json.parseToJsonElement(text).jsonObject
        fun bytes(key: String) = Base64.getDecoder().decode(envelope.getValue(key).jsonPrimitive.content)
        val sealed = bytes("ciphertext")
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(
            PBEKeySpec(password.toCharArray(), bytes("salt"), 600_000, 256)
        )
        val reader = Cipher.getInstance("AES/GCM/NoPadding")
        reader.init(Cipher.DECRYPT_MODE, SecretKeySpec(key.encoded, "AES"), GCMParameterSpec(128, sealed, 0, 12))
        reader.updateAAD("Momently.Encrypted.1".encodeToByteArray())
        assertEquals(input, reader.doFinal(sealed, 12, sealed.size - 12).decodeToString())
        sealed[12] = (sealed[12].toInt() xor 1).toByte()
        val altered = JsonObject(envelope + ("ciphertext" to JsonPrimitive(Base64.getEncoder().encodeToString(sealed))))
        assertFailsWith<VaultLocked> { BackupCipher.decrypt(altered.toString(), password) }
        assertFailsWith<IllegalArgumentException> { BackupCipher.encrypt(input, "") }
        Unit
    }
}
