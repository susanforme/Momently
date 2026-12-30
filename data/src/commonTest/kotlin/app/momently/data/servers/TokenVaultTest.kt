package app.momently.data.servers

import app.momently.media.ServerKind
import app.momently.media.ServerProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class TokenVaultTest {
    private val profile = ServerProfile(
        "local-01", ServerKind.JELLYFIN, "Home", "https://media.example/Proxy", "server", "user", "Alice",
    )

    private class MemoryStore : VaultStore {
        val values = mutableMapOf<String, String>()
        override fun read(key: String) = values[key]
        override fun write(key: String, value: String) { values[key] = value }
        override fun delete(key: String) { values.remove(key) }
    }

    @Test
    fun tmdbSurvivesReopenAndCannotBeSwappedWithServerAccounts() = runTest {
        val store = MemoryStore()
        val vault = BoundVault { store }
        val token = "a".repeat(120)
        vault.saveTmdbToken(token)
        val key = store.values.keys.single()
        vault.write(profile, "b".repeat(64))
        assertEquals(token, BoundVault { store }.tmdbToken())
        assertFailsWith<IllegalStateException> { vault.saveTmdbToken("bad") }
        assertEquals(token, vault.tmdbToken())
        store.values[key] = store.values.filterKeys { it != key }.values.single()
        assertFailsWith<IllegalStateException> { vault.tmdbToken() }
        vault.removeTmdbToken()
        assertNull(vault.tmdbToken())
        assertEquals("b".repeat(64), vault.read(profile))
    }

    @Test
    fun isolatesIdentityAndAddressWhileAllowingDisplayNameChanges() = runTest {
        val store = MemoryStore()
        val vault = BoundVault { store }
        assertNull(vault.read(profile))
        vault.write(profile, "sample")
        val key = store.values.keys.single()
        assertTrue(key.matches(Regex("[a-f0-9]{64}")))
        assertEquals("sample", BoundVault { store }.read(profile.copy(name = "Renamed")))
        for (different in listOf(
            profile.copy(kind = ServerKind.EMBY),
            profile.copy(id = "local-02"),
            profile.copy(baseUrl = "https://another.example/Proxy"),
            profile.copy(baseUrl = "https://media.example/proxy"),
            profile.copy(baseUrl = "https://media.example:8920/Proxy"),
            profile.copy(serverId = "server2"),
            profile.copy(username = "alice"),
            profile.copy(userId = "other"),
            profile.copy(serverId = "serveru", userId = "ser"),
        )) {
            assertNull(vault.read(different))
            vault.write(different, "other")
            assertEquals("sample", vault.read(profile))
            vault.delete(different)
        }
        vault.write(profile, "updated")
        assertEquals("updated", vault.read(profile))
        vault.delete(profile)
        vault.delete(profile)
        assertNull(vault.read(profile))
        assertTrue(store.values.isEmpty())
    }

    @Test
    fun rejectsSwappedOrMalformedValuesAndInvalidTokenSyntax() = runTest {
        val store = MemoryStore()
        val vault = BoundVault { store }
        vault.write(profile, "first")
        val key = store.values.keys.single()
        vault.write(profile.copy(userId = "second"), "second")
        store.values[key] = store.values.entries.single { it.key != key }.value
        assertFailsWith<IllegalStateException> { vault.read(profile) }
        for (bad in listOf("", "line\nbreak", "a".repeat(1025))) {
            assertFailsWith<IllegalStateException> { vault.write(profile, bad) }
            store.values[key] = "$key:$bad"
            assertFailsWith<IllegalStateException> { vault.read(profile) }
        }
    }

    @Test
    fun unavailableBackendFailsClosedWithoutLeakingDetailsAndPreservesCancellation() = runTest {
        val vault = BoundVault { error("sensitive diagnostic") }
        val failure = assertFailsWith<IllegalStateException> { vault.read(profile) }
        // Coroutine stack recovery can wrap the sanitized failure in another exception.
        generateSequence<Throwable>(failure) { it.cause }.forEach {
            assertEquals("Secure storage unavailable", it.message)
        }
        assertFailsWith<IllegalStateException> { vault.write(profile, "sample") }
        assertFailsWith<IllegalStateException> { vault.delete(profile) }
        val cancelled = BoundVault { throw CancellationException() }
        assertFailsWith<CancellationException> { cancelled.read(profile) }
    }
}
