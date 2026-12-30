package app.momently.data.vault

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class ArchiveInteropTest {
    @Test fun decryptsIndependentUtf8Envelope() = runTest {
        // Independently generated with Python hashlib.pbkdf2_hmac and cryptography AESGCM.
        val text = """{"format":"Momently.Encrypted.1","salt":"vCxgy1LaFWSYHCZX74uMQg==","ciphertext":"i358+xQbccmR4KsRMjKnp5ZUu6tOOmwjQaEtSDQkMrWDlhsjGhi8NenjJSJ7pNcSLO0="}"""
        assertTrue(BackupCipher.encrypted(text))
        assertEquals("""{"title":"电影🎬"}""", BackupCipher.decrypt(text, "山海之间 · Momently"))
    }
}
