package app.momently.data.servers

import app.momently.media.GameStore.EPIC
import app.momently.media.GameStore.STEAM
import kotlin.test.*
import kotlinx.coroutines.test.runTest

class StoreSessionVaultTest {
    private val steam = "76561198000000001"
    private val epic = "aB0123456789cDeF".repeat(2)
    private val longAccess = (33..126).map(Int::toChar).joinToString("").repeat(175).take(16_384)
    private var now = 1_800_000_000L

    private class Memory : VaultStore {
        val entries = mutableMapOf<String, String>()
        var failWrite = -1
        var failAfterWrite = false
        override fun read(key: String) = entries[key]
        override fun write(key: String, value: String) {
            check(key.matches(Regex("[0-9a-f]{64}")))
            check(value.encodeToByteArray().size in 1..MAX_SECRET_BYTES)
            val fail = --failWrite == 0
            if (!fail || failAfterWrite) entries[key] = value
            if (fail) error("Sensitive backend failure")
        }
        override fun delete(key: String) { entries.remove(key) }
    }

    private val memory = Memory()
    private fun reopen() = BoundVault({ now }) { memory }

    @Test fun expiryClearsOnlyItsOwnStoreAcrossReopens() = runTest {
        val apiKey = "b".repeat(32)
        reopen().saveSteamLogin(steam, apiKey)
        val apiEntries = memory.entries.toMap()
        val session = StoreSession(steam, longAccess, now + 1)
        assertFalse(session.toString().contains(steam))
        assertFalse(session.toString().contains(longAccess))
        reopen().saveStoreSession(EPIC, StoreSession(epic, "!", now + 10))
        val other = memory.entries.toMap()
        reopen().saveStoreSession(STEAM, session)
        val saved = assertNotNull(reopen().storeSession(STEAM))
        assertEquals(steam, saved.account)
        assertEquals(longAccess, saved.access)
        assertEquals(now + 1, saved.expiresAt)
        now++
        assertNull(reopen().storeSession(STEAM))
        assertEquals(other, memory.entries)
        assertEquals("!", reopen().storeSession(EPIC)?.access)
        reopen().removeStoreSession(EPIC)
        reopen().removeStoreSession(EPIC)
        assertEquals(apiEntries, memory.entries)
        assertEquals(steam to apiKey, reopen().steamLogin())
    }

    @Test fun malformedOrExpiredReplacementsCannotOverwriteAValidSession() = runTest {
        val vault = reopen()
        vault.saveStoreSession(EPIC, StoreSession(epic, longAccess, Long.MAX_VALUE))
        val before = memory.entries.toMap()
        for (bad in listOf("", "a b", "\n", "汉", "a".repeat(16_385), "a\u007F")) {
            assertFailsWith<IllegalStateException> { vault.saveStoreSession(EPIC, StoreSession(epic, bad, now + 1)) }
        }
        for ((store, account) in listOf(STEAM to epic, EPIC to steam, EPIC to "g".repeat(32), STEAM to "1".repeat(18))) {
            assertFailsWith<IllegalStateException> { vault.saveStoreSession(store, StoreSession(account, "a", now + 1)) }
        }
        assertFailsWith<IllegalStateException> { vault.saveStoreSession(EPIC, StoreSession(epic, "a", now)) }
        assertEquals(before, memory.entries)
        vault.saveStoreSession(EPIC, StoreSession(epic, "a:b", now + 1))
        assertEquals("a:b", reopen().storeSession(EPIC)?.access)
        assertEquals(1, memory.entries.size)
        vault.removeStoreSession(EPIC)
        assertTrue(memory.entries.isEmpty())
    }

    @Test fun failedStagingAndPublicationLeaveOnlyThePreviousCompleteSession() = runTest {
        val vault = reopen()
        val next = StoreSession(steam, "a".repeat(2400), now + 2)
        vault.saveStoreSession(STEAM, next)
        val count = memory.entries.size
        assertTrue(count > 1)
        vault.removeStoreSession(STEAM)
        for (old in listOf(null, StoreSession(steam, "b".repeat(1400), now + 1))) {
            if (old != null) vault.saveStoreSession(STEAM, old)
            val before = memory.entries.toMap()
            for (after in listOf(false, true)) for (attempt in 1..count) {
                memory.failAfterWrite = after
                memory.failWrite = attempt
                val error = assertFailsWith<IllegalStateException> { vault.saveStoreSession(STEAM, next) }
                assertEquals("Secure storage unavailable", error.message)
                assertEquals(before, memory.entries)
                assertEquals(old?.access, reopen().storeSession(STEAM)?.access)
            }
        }
        vault.saveStoreSession(STEAM, next)
        assertEquals(count, memory.entries.size)
        assertEquals(next.access, reopen().storeSession(STEAM)?.access)
    }

    @Test fun staleDenialCannotClearAReplacementAcrossVaultInstances() = runTest {
        val request = reopen()
        val login = reopen()
        login.saveStoreSession(EPIC, StoreSession(epic, "separate", now + 60))
        val other = memory.entries.toMap()
        val current = StoreSession(steam, longAccess, now + 60)
        for (old in listOf(
            StoreSession(steam, longAccess.dropLast(1) + "!", current.expiresAt),
            StoreSession(steam, longAccess, current.expiresAt - 1),
            StoreSession("76561198000000002", longAccess, current.expiresAt),
        )) {
            login.saveStoreSession(STEAM, old)
            val pending = assertNotNull(request.storeSession(STEAM))
            login.saveStoreSession(STEAM, current)
            val replacement = memory.entries.toMap()
            request.removeStoreSessionIfCurrent(STEAM, pending)
            assertEquals(replacement, memory.entries)
        }
        val denied = assertNotNull(request.storeSession(STEAM))
        request.removeStoreSessionIfCurrent(STEAM, denied)
        request.removeStoreSessionIfCurrent(STEAM, denied)
        assertNull(login.storeSession(STEAM))
        assertEquals(other, memory.entries)
    }

    @Test fun rejectsSwappedHeadsAndDamagedOrMissingFragments() = runTest {
        val vault = reopen()
        vault.saveStoreSession(STEAM, StoreSession(steam, "first", now + 2))
        val steamKey = memory.entries.keys.single()
        vault.saveStoreSession(EPIC, StoreSession(epic, "second", now + 2))
        val epicKey = memory.entries.keys.single { it != steamKey }
        memory.entries[steamKey] = memory.entries.getValue(epicKey)
        assertFailsWith<IllegalStateException> { vault.storeSession(STEAM) }
        vault.saveStoreSession(EPIC, StoreSession(epic, longAccess, now + 3))
        val key = memory.entries.keys.first { it != epicKey && it != steamKey }
        val part = memory.entries.getValue(key)
        memory.entries[key] = part.dropLast(1) + if (part.last() == 'a') "b" else "a"
        assertFailsWith<IllegalStateException> { vault.storeSession(EPIC) }
        memory.entries.remove(key)
        assertFailsWith<IllegalStateException> { vault.storeSession(EPIC) }
        vault.removeStoreSession(EPIC)
        assertEquals(setOf(steamKey), memory.entries.keys)
    }
}
