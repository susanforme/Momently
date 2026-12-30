package app.momently.data

import app.momently.data.vault.JournalVault
import app.momently.media.BackupSummary
import app.momently.media.BackupVault
import app.momently.media.MediaKind
import app.momently.media.SearchFilter
import app.momently.media.VaultSettings
import app.momently.media.VaultVersion
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.sql.DriverManager
import kotlin.io.path.deleteRecursively
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first

/** Exercise the empty-library import path without obtaining an import handle for the live library. */
suspend fun BackupVault.verifyDesktopRecovery(
    settings: VaultSettings, version: VaultVersion, expectedHead: String,
): BackupSummary = (this as JournalVault).verifyRecovery(settings, version, expectedHead) { document ->
    withRecoveryDatabase { database -> restoreAndVerify(database, document, version.artwork) }
}

/**
 * Produce an inert, closed database and its originals in a new private directory.
 * The caller owns the destination even on cancellation or a failed final pointer check.
 * onStaged may record file identities for cleanup; only successful return authorizes use.
 * No device schedules, sync state, screenshots or credentials are inherited.
 */
suspend fun BackupVault.stageDesktopRecovery(
    settings: VaultSettings, version: VaultVersion, expectedHead: String, destination: Path,
    onStaged: () -> Unit = {},
): BackupSummary = (this as JournalVault).verifyRecovery(settings, version, expectedHead) { document ->
    require(destination.fileName.toString() == DATABASE_NAME)
    withRecoveryDatabase { database ->
        val summary = restoreAndVerify(database, document, version.artwork)
        copyClosedLibrary(database, destination)
        Files.newDirectoryStream(destination.parent).use { entries ->
            val originals = destination.resolveSibling("$DATABASE_NAME.originals")
            check(entries.all { it == destination || it == originals })
        }
        onStaged()
        summary
    }
}

@OptIn(kotlin.io.path.ExperimentalPathApi::class)
internal suspend fun <T> withRecoveryDatabase(action: suspend (Path) -> T): T {
    val root = Path.of(System.getProperty("java.io.tmpdir")).toRealPath()
    val privateFolder = if ("posix" in root.fileSystem.supportedFileAttributeViews()) {
        val permissions = PosixFilePermissions.fromString("rwx------")
        Files.createTempDirectory(root, "momently-recovery-", PosixFilePermissions.asFileAttribute(permissions))
    } else Files.createTempDirectory(root, "momently-recovery-")
    try {
        return action(privateFolder.resolve(DATABASE_NAME))
    } finally {
        // Path deletion does not follow links. Cleanup also runs when the verification is cancelled.
        privateFolder.deleteRecursively()
    }
}

private suspend fun restoreAndVerify(database: Path, document: String, artwork: Boolean): BackupSummary {
    currentCoroutineContext().ensureActive()
    val temporary = openMediaLibrary(database)
    val summary = try {
        val review = (temporary.backup as SqlLibraryBackup).reviewVersion(document)
        check(review.skipped == null && review.summary.canRestore)
        review.confirm().also { check(it == review.summary) }
    } finally {
        temporary.close()
    }

    currentCoroutineContext().ensureActive()
    check(Files.isRegularFile(database, NOFOLLOW_LINKS))
    DriverManager.getConnection("jdbc:sqlite:${database.toUri().toASCIIString()}?mode=ro").use { connection ->
        connection.createStatement().use { statement ->
            statement.executeQuery("PRAGMA integrity_check").use { rows ->
                check(rows.next() && rows.getString(1) == "ok" && !rows.next())
            }
            statement.executeQuery("PRAGMA foreign_key_check").use { rows -> check(!rows.next()) }
        }
    }
    val reopened = openMediaLibrary(database)
    try {
        // Re-export reads every included original and checks its digest. Fail closed on
        // dropped records, legacy fields or normalization that would change the snapshot.
        check((reopened.backup as SqlLibraryBackup).exportVersion(artwork) == document)
        reopened.rebuildSearchIndex()
        val all = SearchFilter(kinds = MediaKind.entries.toSet())
        reopened.searchPage("", all, 1).first()
        return summary
    } finally {
        reopened.close()
    }
}
