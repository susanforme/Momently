package app.momently.data.vault

import app.momently.data.servers.BoundVault
import app.momently.data.servers.VaultStore as CredentialStore
import app.momently.media.ServerKind
import app.momently.media.ServerProfile
import app.momently.media.VaultUnavailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class ScheduleKeyTest {
    private class Memory : CredentialStore {
        val values = mutableMapOf<String, String>()
        var writes = 0
        override fun read(key: String) = values[key]
        override fun write(key: String, value: String) {
            writes++
            values[key] = value
        }
        override fun delete(key: String) { values.remove(key) }
    }

    @Test
    fun concurrentClientsShareOneSecretAndDeletionOnlyAffectsThatSchedule() = runTest {
        val backend = Memory()
        val keys = DeviceScheduleKey { backend }
        val results = List(10) { async { DeviceScheduleKey { backend }.getOrCreate("first") } }.awaitAll()
        assertTrue(results.all { it == results.first() && it.matches(Regex("[a-f0-9]{64}")) })
        assertEquals(1, backend.writes)
        val second = keys.getOrCreate("other")
        assertTrue(second != results.first())
        assertTrue(backend.values.keys.all { it.matches(Regex("[a-f0-9]{64}")) })
        val tokens = BoundVault { backend }
        val profile = ServerProfile("first", ServerKind.EMBY, "Home", "https://example.test", "srv", "user", "alex")
        tokens.write(profile, "test-token")
        keys.delete("first")
        keys.delete("first")
        assertTrue(second == keys.getOrCreate("other"))
        assertTrue(results.first() != keys.getOrCreate("first"))
        assertEquals("test-token", tokens.read(profile))
    }

    @Test
    fun swappedOrCorruptRecordsNeverCreateReplacementKeys() = runTest {
        val backend = Memory()
        val keys = DeviceScheduleKey { backend }
        keys.getOrCreate("first")
        val slot = backend.values.keys.single()
        keys.getOrCreate("second")
        backend.values[slot] = backend.values.entries.single { it.key != slot }.value
        assertFailsWith<VaultUnavailable> { keys.getOrCreate("first") }
        backend.values[slot] = "corrupt"
        assertFailsWith<VaultUnavailable> { keys.getOrCreate("first") }
        assertEquals(2, backend.writes)
    }

    @Test
    fun failedWritesAndUnavailableBackendsCannotReturnVolatileSecrets() = runTest {
        val lostWrite = DeviceScheduleKey {
            object : CredentialStore {
                override fun read(key: String): String? = null
                override fun write(key: String, value: String) = Unit
                override fun delete(key: String) = Unit
            }
        }
        assertFailsWith<VaultUnavailable> { lostWrite.getOrCreate("first") }
        val locked = DeviceScheduleKey { error("private backend information") }
        assertFailsWith<VaultUnavailable> { locked.getOrCreate("first") }
        assertFailsWith<VaultUnavailable> { locked.delete("first") }
        val cancelled = DeviceScheduleKey { throw CancellationException() }
        assertFailsWith<CancellationException> { cancelled.getOrCreate("first") }
    }
}
