package app.momently.data.vault

import app.momently.data.SqlLibraryBackup
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*
import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toPath

class RetentionArchiveTest {
    private val password = "archive-private-password"
    private fun fixture(test: suspend (MediaLibrary, Path, VaultSettings) -> Unit) = runBlocking {
        val root = Files.createTempDirectory("retention-archive")
        val library = openMediaLibrary(root.resolve("local.db"))
        try {
            test(library, root, VaultSettings(location = root.resolve("source").toString(), password = password))
        } finally {
            library.close()
            root.toFile().deleteRecursively()
        }
    }

    private suspend fun BackupVault.review(settings: VaultSettings, pins: Set<String> = emptySet()) =
        (this as VaultRetention).openRetention(settings, history(settings)).preview(1, pins)

    private fun Path.files() = toFile().walkTopDown().filter { it.isFile }
        .associate { it.relativeTo(toFile()).path to it.readBytes().digest() }

    @Test fun rekeysOnlySelectedVersionsAndPreservesSeparatedDuplicateSnapshots() = fixture { library, root, settings ->
        val vault = checkNotNull(library.backup.vault)
        val id = library.movies.addMovie("Private archive film", null, null, null)
        val first = vault.backup(settings)
        library.movies.setRating(id, 15)
        vault.backup(settings)
        library.movies.setRating(id, null)
        val latest = vault.backup(settings)
        val source = root.resolve("source")
        val before = source.files()
        val plan = vault.review(settings, setOf(first.id))
        assertEquals(3, plan.versions.size)
        val result = assertNotNull(plan.archive).invoke()
        assertEquals(2, result.versions)
        val backups = root.resolve("local.db.vault/backups")
        Files.createDirectories(backups.resolve("archive-00000000-0000-0000-0000-000000000000/.building"))
        Files.createDirectories(backups.resolve("archive-11111111-1111-1111-1111-111111111111/momently-v1"))
        assertEquals(listOf(result.location), (vault as VaultRetention).localArchives())
        assertEquals(before, source.files())
        val copy = VaultSettings(location = result.location, password = password)
        val versions = vault.history(copy)
        assertEquals(listOf(latest.millis, first.millis), versions.map { it.millis })
        assertEquals(2, versions.map { it.id }.distinct().size)
        assertEquals(0, versions.first().changedBlocks)
        assertTrue(versions.none { it.id in setOf(first.id, latest.id) })
        val folder = root.resolve("local.db.vault/backups").resolve(result.location).resolve("momently-v1")
        val opened = Versions.open(LocalStore(folder.toString().toPath(), null), copy, "head")
        for (version in versions) {
            assertEquals(library.backup.exportJson(), opened.read(version.id))
        }
        assertFalse(Files.exists(folder.resolve("sync")))
        assertFalse(Files.exists(folder.resolve("images")))
        assertFalse(folder.toFile().walkTopDown().filter { it.isFile }.any {
            it.readText().let { text -> "Private archive film" in text || password in text }
        })
        assertFailsWith<VaultLocked> { vault.history(VaultSettings(location = result.location, password = "wrong-password")) }
        assertEquals(before, source.files())
    }

    @Test fun changesToHeadPolicyOrUnselectedAncestorsAbortWithoutPublishing() = fixture { library, root, settings ->
        val vault = checkNotNull(library.backup.vault)
        val id = library.movies.addMovie("First", null, null, null)
        val first = vault.backup(settings)
        val stale = assertNotNull(vault.review(settings).archive)
        library.movies.setRating(id, 18)
        vault.backup(settings)
        assertFailsWith<VaultChanged> { stale() }
        val review = vault.review(settings)
        val stalePolicy = assertNotNull(review.archive)
        review.save()
        assertFailsWith<VaultChanged> { stalePolicy() }
        val current = assertNotNull(vault.review(settings).archive)
        val manifest = root.resolve("source/momently-v1/versions").resolve(first.id)
        Files.writeString(manifest, "damaged")
        assertFailsWith<IllegalStateException> { current() }
        assertTrue(root.resolve("local.db.vault/backups").files().isEmpty())
        assertTrue((vault as VaultRetention).localArchives().isEmpty())
    }

    @Test fun rejectsInvalidDocumentsAndOffersNoPlaintextCopy() = fixture { library, root, settings ->
        val vault = checkNotNull(library.backup.vault)
        val plain = VaultSettings(location = "plain", encrypted = false)
        vault.backup(plain)
        assertNull(vault.review(plain).archive)
        val legacy = library.backup.exportJson().dropLast(1) +
            ""","customFields":[{"kind":"MOVIE","mediaId":"id","name":"local","value":"private"}]}"""
        assertFailsWith<IllegalArgumentException> { (library.backup as SqlLibraryBackup).validateVersion(legacy, false) }
        val target = LocalStore(root.resolve("source/momently-v1").toString().toPath(), null)
        Versions.open(target, settings, "head").publish("{}", false)
        val archive = assertNotNull(vault.review(settings).archive)
        val before = root.files()
        assertFailsWith<IllegalArgumentException> { archive() }
        assertEquals(before, root.files())
    }

    @Test fun stagingNeverOverwritesOrDiscardsAnUnrelatedFile() = fixture { _, root, _ ->
        val folder = Files.createDirectory(root.resolve("stage"))
        val destination = ArchiveDestination(folder.toString().toPath())
        Files.writeString(folder.resolve("head"), "foreign")
        assertFailsWith<VaultChanged> { destination.write("head", byteArrayOf(1), null) }
        destination.write("config", byteArrayOf(2), null)
        Files.writeString(folder.resolve("config"), "replacement")
        destination.discard()
        assertEquals("foreign", Files.readString(folder.resolve("head")))
        assertEquals("replacement", Files.readString(folder.resolve("config")))
    }

    @Test fun readOnlySourceRejectsCrossStreamAccessAndRacesDuringCopy() = fixture { library, root, settings ->
        val vault = checkNotNull(library.backup.vault)
        vault.backup(settings)
        val delegate = LocalStore(root.resolve("source/momently-v1").toString().toPath(), null)
        var copying = false
        var stale = false
        val source = RetentionSource(object : VaultStore {
            override suspend fun read(path: String): ByteArray? {
                if (copying && path.startsWith("objects/")) stale = true
                return if (stale && path == "head") null else delegate.read(path)
            }
            override suspend fun write(path: String, bytes: ByteArray, expected: ByteArray?) = fail("Source write")
        })
        assertFailsWith<IllegalArgumentException> { source.read("sync") }
        assertFailsWith<IllegalArgumentException> { source.read("images") }
        assertFailsWith<IllegalStateException> { source.write("head", byteArrayOf(1), null) }
        val versions = Versions.open(source, settings, "head")
        val report = versions.previewRetention(1, emptySet())
        val destination = ArchiveDestination(root.resolve("temporary").toString().toPath())
        copying = true
        assertFailsWith<VaultChanged> {
            versions.archiveTo(destination, password, report, (library.backup as SqlLibraryBackup)::validateVersion)
        }
        assertNull(destination.read("head"))
    }
}
