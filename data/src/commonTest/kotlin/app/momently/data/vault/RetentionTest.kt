package app.momently.data.vault

import app.momently.media.*
import kotlin.io.encoding.Base64
import kotlin.test.*
import kotlinx.coroutines.test.runTest

class RetentionTest {
    private fun key(n: Int) = n.toString(16).padStart(64, '0')
    private fun version(id: String) = VaultVersion(id, 1, 0, false)

    @Test
    fun readsPastHistoryPageAndProtectsAncestorsIncludingOldPins() = runTest {
        val plan = auditRetention(key(105), 2, setOf(key(1), key(105))) { id ->
            val n = id.toInt(16)
            version(id) to if (n == 1) null else key(n - 1)
        }
        assertEquals(105, plan.size)
        assertEquals(listOf(key(105), key(104)), plan.filter { it.recent }.map { it.version.id })
        assertEquals(listOf(key(105), key(1)), plan.filter { it.pinned }.map { it.version.id })
        assertFalse(plan.first().referencedByChild)
        assertTrue(plan.drop(1).all { it.referencedByChild })
        assertTrue(auditRetention(null, 1, emptySet()) { error("No head") }.isEmpty())
    }

    @Test
    fun cyclesMissingParentsInvalidPoliciesAndUnknownPinsNeverYieldPartialPlans() = runTest {
        assertFailsWith<IllegalStateException> {
            auditRetention(key(1), 1, emptySet()) { version(it) to key(1) }
        }
        assertFailsWith<IllegalStateException> {
            auditRetention(key(2), 1, emptySet()) {
                if (it == key(1)) error("Missing parent")
                version(it) to key(1)
            }
        }
        assertFailsWith<IllegalArgumentException> {
            auditRetention(key(1), 1, setOf(key(2))) { version(it) to null }
        }
        assertFailsWith<IllegalArgumentException> {
            auditRetention(key(1), 0, emptySet()) { error("Bad policy") }
        }
    }

    @Test
    fun checksRealManifestPayloadAndRejectsMissingDataAndConcurrentChangesWithoutWrites() = runTest {
        val payload = """{"format":"Momently"}""".encodeToByteArray()
        val hash = payload.digest()
        val salt = Base64.encode(ByteArray(16))
        val check = Base64.encode("Momently vault v1".encodeToByteArray())
        val config = """{"version":1,"encrypted":false,"salt":"$salt","check":"$check"}""".encodeToByteArray()
        val manifest = """{"parent":null,"millis":1,"artwork":false,"uploaded":1,
            "blocks":[{"hash":"$hash","file":"$hash","size":${payload.size}}],"digest":"$hash"}""".encodeToByteArray()
        val head = manifest.digest()
        var missing = false
        var racing = false
        var changed = false
        val store = object : VaultStore {
            override suspend fun read(path: String): ByteArray? = when (path) {
                "config" -> config
                "head" -> (if (changed) key(9) else head).encodeToByteArray()
                "versions/$head" -> manifest
                "objects/$hash" -> {
                    if (racing) changed = true
                    if (missing) null else payload
                }
                else -> error("Unexpected stream")
            }
            override suspend fun write(path: String, bytes: ByteArray, expected: ByteArray?) =
                fail("An audit must never write")
        }
        val versions = Versions.open(store, VaultSettings(encrypted = false), "head")
        assertEquals(head, versions.previewRetention(1, emptySet()).single().version.id)
        missing = true
        assertFailsWith<IllegalStateException> { versions.previewRetention(1, emptySet()) }
        missing = false
        racing = true
        assertFailsWith<VaultChanged> { versions.previewRetention(1, emptySet()) }
    }
}
