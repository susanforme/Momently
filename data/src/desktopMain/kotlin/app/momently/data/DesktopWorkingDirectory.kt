package app.momently.data

import app.momently.media.LibraryBackup
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.PosixFilePermissions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Estimates cover the database (including active sidecars) and originals only. No SQLite files are opened. */
data class DirectoryReport(
    val current: Path,
    val databaseBytes: Long,
    val originalBytes: Long,
    val target: Path?,
    val issue: DirectoryIssue? = null,
    val availableBytes: Long? = null,
) {
    val requiredBytes = Math.addExact(databaseBytes, originalBytes)
}

enum class DirectoryIssue { INVALID, NESTED, REMOTE, PERMISSION, OCCUPIED, CAPACITY }

private val networkTypes = setOf(
    "nfs", "nfs4", "cifs", "smbfs", "smb3", "afpfs", "webdav", "davfs", "sshfs", "fuse.sshfs", "9p",
)

class DesktopWorkingDirectory internal constructor(
    private val database: Path,
    private val capacity: (Path) -> Long = { Files.getFileStore(it).usableSpace },
) {
    private fun Path.attributes(): BasicFileAttributes =
        Files.readAttributes(this, BasicFileAttributes::class.java, NOFOLLOW_LINKS)

    private fun Path.checkedSize(): Long {
        val info = attributes()
        check(info.isRegularFile && !info.isSymbolicLink && Files.isReadable(this))
        return info.size()
    }

    suspend fun inspect(target: Path? = null): DirectoryReport = inspect(target, null)

    internal suspend fun inspect(target: Path?, reserved: Path?): DirectoryReport = withContext(Dispatchers.IO) {
        val home = database.parent.toRealPath()
        fun sibling(suffix: String) = database.resolveSibling(database.fileName.toString() + suffix)
        var databaseBytes = database.checkedSize()
        for (suffix in listOf("-wal", "-shm", "-journal")) {
            val file = sibling(suffix)
            if (!Files.notExists(file, NOFOLLOW_LINKS)) databaseBytes = Math.addExact(databaseBytes, file.checkedSize())
        }
        val originals = sibling(".originals")
        var originalBytes = 0L
        if (!Files.notExists(originals, NOFOLLOW_LINKS)) {
            check(Files.isDirectory(originals, NOFOLLOW_LINKS))
            Files.walk(originals).use { paths ->
                for (file in paths.iterator()) {
                    ensureActive()
                    if (Files.isDirectory(file, NOFOLLOW_LINKS)) continue
                    originalBytes = Math.addExact(originalBytes, file.checkedSize())
                }
            }
        }
        val report = DirectoryReport(home, databaseBytes, originalBytes, target)
        if (target == null) report else try {
            report.checkTarget(target, reserved)
        } catch (_: IOException) {
            report.copy(issue = DirectoryIssue.PERMISSION)
        } catch (_: SecurityException) {
            report.copy(issue = DirectoryIssue.PERMISSION)
        }
    }

    // This advisory check never creates a probe file or changes directory permissions.
    private fun DirectoryReport.checkTarget(folder: Path, reserved: Path?): DirectoryReport {
        if (folder.toString().replace('\\', '/').startsWith("//")) return copy(issue = DirectoryIssue.REMOTE)
        if (!folder.isAbsolute || folder.parent == null || folder != folder.normalize() ||
            (folder.fileSystem.separator != "\\" && '\\' in folder.toString()) ||
            !Files.isDirectory(folder, NOFOLLOW_LINKS)) return copy(issue = DirectoryIssue.INVALID)
        val path = folder.toRealPath()
        if (path.startsWith(current) || current.startsWith(path)) return copy(issue = DirectoryIssue.NESTED)
        val store = Files.getFileStore(path)
        if (store.type().lowercase() in networkTypes) return copy(issue = DirectoryIssue.REMOTE)
        // A writable bind mount may share its device ID with a read-only root. On POSIX the
        // effective W_OK check on the selected path reflects that mount's actual permissions.
        val posix = store.supportsFileAttributeView("posix")
        if (!Files.isReadable(path) || !Files.isWritable(path) || (!posix && store.isReadOnly)) {
            return copy(issue = DirectoryIssue.PERMISSION)
        }
        if (posix) {
            val permissions = Files.getPosixFilePermissions(path, NOFOLLOW_LINKS)
            if (permissions != PosixFilePermissions.fromString("rwx------")) return copy(issue = DirectoryIssue.PERMISSION)
        }
        if (Files.newDirectoryStream(path).use { entries -> entries.any { it != reserved } }) return copy(issue = DirectoryIssue.OCCUPIED)
        val available = capacity(path)
        return copy(
            target = path, availableBytes = available,
            issue = if (available < requiredBytes) DirectoryIssue.CAPACITY else null,
        )
    }
}

/** Use the currently open library, including a caller-selected database, never the process environment. */
fun LibraryBackup.desktopWorkingDirectory(): DesktopWorkingDirectory? {
    val originals = (this as? SqlLibraryBackup)?.files?.library?.toString()?.let { Path.of(it) } ?: return null
    val name = originals.fileName.toString()
    if (!name.endsWith(".originals")) return null
    return DesktopWorkingDirectory(originals.resolveSibling(name.removeSuffix(".originals")))
}
