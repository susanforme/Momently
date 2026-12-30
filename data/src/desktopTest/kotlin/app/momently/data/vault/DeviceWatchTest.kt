package app.momently.data.vault

import app.momently.data.SqlLibraryBackup
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class DeviceWatchTest {
    @Test fun consentAndPollingSurviveRestartWithoutApplyingOrUploadingRecords() = runBlocking {
        val dir = Files.createTempDirectory("momently-watch")
        val pc = openMediaLibrary(dir.resolve("pc.db"))
        val phone = openMediaLibrary(dir.resolve("phone.db"))
        val root = dir.resolve("private")
        var now = 1_800_000_000_000L
        var locked = false
        var requests = 0
        val keys = object : ScheduleKey {
            override suspend fun getOrCreate(id: String): String {
                requests++
                check(!locked)
                return "device-only-passphrase"
            }
            override suspend fun delete(id: String) = Unit
        }
        fun reopen() = JournalVault(pc.backup as SqlLibraryBackup, VaultHome(root.toString(), keys)) { now }
        val saved = VaultSettings(location = "shared", encrypted = false)
        val folder = root.resolve("backups/shared")
        val other = VaultSettings(location = folder.toString(), encrypted = false)
        val pointer = folder.resolve("momently-v1/sync")
        try {
            reopen().schedule(saved, 1)
            val destination = reopen().savedDestination()
            val before = requests
            reopen().checkSavedSync()
            assertEquals(before, requests)
            assertEquals(DeviceWatchStatus(), reopen().watchStatus())
            reopen().watchDestination(destination)
            reopen().checkSavedSync()
            assertFalse(Files.exists(pointer))
            assertEquals(DeviceWatchStatus(true, checkedAt = now), reopen().watchStatus())

            phone.movies.addMovie("From phone", null, 17, null)
            checkNotNull(phone.backup.vault).sync(other).confirm(emptySet())
            val published = Files.readAllBytes(pointer)
            reopen().checkSavedSync()
            assertFalse(reopen().watchStatus().changed)
            now += 60_000
            reopen().checkSavedSync()
            assertTrue(reopen().watchStatus().changed)
            assertTrue(pc.movies.entries.first().isEmpty())
            assertContentEquals(published, Files.readAllBytes(pointer))

            locked = true
            now += 60_000
            reopen().checkSavedSync()
            assertEquals(now + 120_000, reopen().watchStatus().retryAt)
            assertTrue(reopen().watchStatus().changed)
            val firstFailure = requests
            now += 60_000
            reopen().checkSavedSync()
            assertEquals(firstFailure, requests)
            now += 60_000
            reopen().checkSavedSync()
            assertEquals(now + 240_000, reopen().watchStatus().retryAt)
            locked = false
            now += 3_600_000
            reopen().runIfDue()
            reopen().checkSavedSync()
            val preview = reopen().syncSaved(destination)
            assertTrue(reopen().watchStatus().changed)
            assertNull(reopen().watchStatus().retryAt)
            preview.confirm(emptySet())
            assertFalse(reopen().watchStatus().changed)
            assertEquals(17, pc.movies.entries.first().single().rating)

            val existing = Files.readAllBytes(pointer)
            Files.delete(pointer)
            now += 60_000
            reopen().checkSavedSync()
            assertFalse(reopen().watchStatus().changed)
            assertEquals(now + 120_000, reopen().watchStatus().retryAt)
            assertFalse(Files.exists(pointer))
            Files.write(pointer, existing)
            now += 120_000
            reopen().checkSavedSync()
            assertEquals(DeviceWatchStatus(true, checkedAt = now), reopen().watchStatus())

            locked = true
            reopen().watchDestination(null)
            assertEquals(DeviceWatchStatus(), reopen().watchStatus())
            locked = false
            reopen().watchDestination(destination)
            reopen().schedule(saved, 6)
            assertFailsWith<VaultChanged> { reopen().watchDestination(destination) }
            assertEquals(DeviceWatchStatus(), reopen().watchStatus())
            reopen().watchDestination(reopen().savedDestination())
            reopen().schedule(saved, 0)
            reopen().checkSavedSync()
            assertEquals(DeviceWatchStatus(), reopen().watchStatus())
        } finally {
            pc.close()
            phone.close()
            dir.toFile().deleteRecursively()
        }
    }

    @Test fun checksCannotReadRecordsOrWriteToDestination() = runBlocking {
        val calls = mutableListOf<String>()
        val store = SyncPointerStore(object : VaultStore {
            override suspend fun read(path: String): ByteArray? {
                calls += path
                return null
            }
            override suspend fun write(path: String, bytes: ByteArray, expected: ByteArray?) {
                calls += path
            }
        })
        assertFailsWith<VaultChanged> { store.read("config") }
        assertNull(store.read("sync"))
        assertFailsWith<IllegalArgumentException> { store.read("images") }
        assertFailsWith<IllegalArgumentException> { store.read("versions/" + "a".repeat(64)) }
        assertFailsWith<IllegalStateException> { store.write("sync", byteArrayOf(1), null) }
        assertEquals(listOf("config", "sync"), calls)
    }
}
