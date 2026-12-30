package app.momently.data.vault

import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*
import kotlinx.coroutines.runBlocking

class RetentionPolicyTest {
    private fun fixture(test: suspend (Path, VaultSettings) -> Unit) = runBlocking {
        val root = Files.createTempDirectory("retention")
        try {
            test(root, VaultSettings(location = root.resolve("target").toString(), encrypted = false))
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    private suspend fun BackupVault.edit(settings: VaultSettings) =
        (this as VaultRetention).openRetention(settings, history(settings))

    private fun Path.files() = toFile().walkTopDown().filter { it.isFile }
        .associate { it.relativeTo(toFile()).path to it.readBytes().digest() }

    @Test fun persistsOnlyAfterExplicitSaveAndIsolatesCopiesAndDevices() = fixture { root, settings ->
        val database = root.resolve("local.db")
        val target = root.resolve("target")
        val copy = root.resolve("copy")
        val first = openMediaLibrary(database)
        val oldest = try {
            val vault = checkNotNull(first.backup.vault)
            val id = first.movies.addMovie("First", null, null, null)
            val original = vault.backup(settings)
            first.movies.setRating(id, 15)
            vault.backup(settings)
            val before = target.files()
            val selection = mutableSetOf(original.id)
            val review = vault.edit(settings).preview(10, selection)
            selection.clear()
            assertTrue(review.versions.last().let { it.pinned && it.referencedByChild })
            assertTrue(vault.edit(settings).pinned.isEmpty())
            review.save()
            assertEquals(before, target.files())
            assertTrue(target.toFile().copyRecursively(copy.toFile()))
            original.id
        } finally {
            first.close()
        }
        val reopened = openMediaLibrary(database)
        val other = openMediaLibrary(root.resolve("other.db"))
        try {
            val vault = checkNotNull(reopened.backup.vault)
            val saved = vault.edit(settings)
            assertEquals(10, saved.keepRecent)
            assertEquals(setOf(oldest), saved.pinned)
            assertTrue(vault.edit(VaultSettings(location = copy.toString(), encrypted = false)).pinned.isEmpty())
            assertTrue(checkNotNull(other.backup.vault).edit(settings).pinned.isEmpty())
            assertFalse(reopened.backup.exportJson().contains(oldest))
            saved.preview(5, emptySet()).save()
            assertTrue(vault.edit(settings).pinned.isEmpty())
        } finally {
            reopened.close()
            other.close()
        }
    }

    @Test fun staleOrInvalidEditsCannotReplaceTheLastVerifiedPolicy() = fixture { root, settings ->
        val library = openMediaLibrary(root.resolve("local.db"))
        try {
            val vault = checkNotNull(library.backup.vault)
            val id = library.movies.addMovie("First", null, null, null)
            val original = vault.backup(settings)
            val edit = vault.edit(settings)
            assertFailsWith<IllegalArgumentException> { edit.preview(0, emptySet()) }
            assertFailsWith<IllegalArgumentException> { edit.preview(10, setOf("0".repeat(64))) }
            val stale = edit.preview(5, emptySet())
            vault.edit(settings).preview(30, setOf(original.id)).save()
            assertFailsWith<VaultChanged> { stale.save() }
            assertFailsWith<VaultChanged> { edit.preview(5, emptySet()) }
            val oldHead = vault.edit(settings).preview(10, emptySet())
            library.movies.setRating(id, 17)
            vault.backup(settings)
            assertFailsWith<VaultChanged> { oldHead.save() }
            val saved = vault.edit(settings)
            assertEquals(30, saved.keepRecent)
            assertEquals(setOf(original.id), saved.pinned)
            val objects = root.resolve("target/momently-v1/objects").toFile()
            objects.listFiles()!!.first().writeText("damaged")
            assertFailsWith<IllegalStateException> { saved.preview(5, emptySet()) }
            assertEquals(30, vault.edit(settings).keepRecent)
        } finally {
            library.close()
        }
    }

    @Test fun keysUseNormalizedDestinationsAndAccountsWithoutCredentials() {
        fun path(location: String, user: String, token: String, namespace: String = "one") =
            retentionPath(VaultSettings(VaultTarget.WEBDAV, location, user, token, password = token), namespace)
        val url = "https://example.org/vault"
        val key = path(url, "A", "old")
        assertTrue(Regex("retention/[0-9a-f]{64}").matches(key))
        assertEquals(key, path("https://EXAMPLE.org:443/vault/", "A", "new"))
        assertNotEquals(key, path(url, "B", "old"))
        assertNotEquals(key, path(url, "A", "old", "two"))
        assertFailsWith<IllegalArgumentException> {
            RetentionPolicy.read("""{"format":2,"keepRecent":10,"pins":[]}""".encodeToByteArray())
        }
    }
}
