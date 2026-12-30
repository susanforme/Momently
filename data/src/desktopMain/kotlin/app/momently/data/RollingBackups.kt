package app.momently.data
import app.momently.media.LibraryBackup
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption.WRITE
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipFile
import javax.swing.filechooser.FileSystemView
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private fun documents(home: Path): Path {
    if (System.getProperty("os.name").startsWith("Windows")) {
        // The shell knows about redirected and localized Documents folders.
        return FileSystemView.getFileSystemView().defaultDirectory.toPath()
    }
    val config = System.getenv("XDG_CONFIG_HOME")?.let { Path.of(it) }?.takeIf { it.isAbsolute }
        ?: home.resolve(".config")
    val dirs = config.resolve("user-dirs.dirs")
    if (Files.isRegularFile(dirs, NOFOLLOW_LINKS) && Files.size(dirs) <= 65536) {
        val raw = Files.readAllLines(dirs).firstOrNull { it.startsWith("XDG_DOCUMENTS_DIR=") }
            ?.substringAfter('=')?.trim()?.removeSurrounding("\"")
        if (!raw.isNullOrBlank()) {
            val path = Path.of(raw.replace("\$HOME", home.toString()))
            if (path.isAbsolute) return path.normalize()
        }
    }
    return home.resolve("Documents")
}

fun rollingBackups(backup: LibraryBackup, scheduled: Boolean = false): RollingBackups {
    val database = checkNotNull(backup.desktopWorkingDirectory()).database
    val home = Path.of(System.getProperty("user.home"))
    val preferred = runCatching { documents(home) }.getOrNull()
    return RollingBackups(backupFolder(preferred, home, database.parent), database, scheduled)
}

// Resolve without creating folders merely by visiting Settings.
internal fun backupFolder(vararg roots: Path?): Path {
    for (root in roots.filterNotNull().distinct()) {
        if (!root.isAbsolute) continue
        val folder = root.resolve("Momently/Backups")
        val usable = runCatching {
            val parent = generateSequence(folder) { it.parent }.first { !Files.notExists(it, NOFOLLOW_LINKS) }
            Files.isDirectory(parent, NOFOLLOW_LINKS) && Files.isWritable(parent) &&
                !Files.isSymbolicLink(root.resolve("Momently"))
        }.getOrDefault(false)
        if (usable) return folder
    }
    error("No writable backup directory")
}

private val savingBackup = Mutex()
private val timestamp = DateTimeFormatter.ofPattern("uuuuMMdd-HHmmss-SSS").withZone(ZoneOffset.UTC)

class RollingBackups internal constructor(val directory: Path, database: Path, scheduled: Boolean = false) {
    // Sharing a Documents folder across libraries must never mix retention scopes.
    private val library = UUID.nameUUIDFromBytes(database.toAbsolutePath().normalize().toString().encodeToByteArray())
    private val prefix = if (scheduled) "Momently-Scheduled-$library-" else "Momently-Auto-$library-"
    private val owned = Regex("${prefix}[0-9]{8}-[0-9]{6}-[0-9]{3}-[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}[.]zip")

    suspend fun save(keep: Int = 5, write: suspend ((ByteArray) -> Unit) -> ArchiveReport): ArchiveReport = savingBackup.withLock {
        require(keep in 1..1000)
        Files.createDirectories(directory)
        check(Files.isDirectory(directory, NOFOLLOW_LINKS) && !Files.isSymbolicLink(directory.parent))
        val temp = Files.createTempFile(directory, ".momently-", ".part")
        try {
            val report = Files.newOutputStream(temp, WRITE, NOFOLLOW_LINKS).buffered().use { output ->
                write(output::write)
            }
            // Restricted online artwork is deliberately excluded. Missing local originals are a failure.
            check(report.omissions.all { it.startsWith("restricted/") })
            FileChannel.open(temp, WRITE, NOFOLLOW_LINKS).use { it.force(true) }
            ZipFile(temp.toFile()).use { zip ->
                for (name in listOf("format", "records.json", "manifest.json", "checksums.sha256")) {
                    check(zip.getEntry(name) != null)
                }
                val buffer = ByteArray(64 * 1024)
                for (entry in zip.entries()) {
                    val crc = CRC32()
                    zip.getInputStream(entry).use { input ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            crc.update(buffer, 0, count)
                        }
                    }
                    check(crc.value == entry.crc)
                }
            }
            currentCoroutineContext().ensureActive()
            val target = directory.resolve("$prefix${timestamp.format(Instant.now())}-${UUID.randomUUID()}.zip")
            Files.move(temp, target, ATOMIC_MOVE)
            // Always keep the file just published, including after a system clock change.
            try {
                val others = Files.newDirectoryStream(directory).use { paths ->
                    paths.filter { it != target && owned.matches(it.fileName.toString()) && Files.isRegularFile(it, NOFOLLOW_LINKS) }
                        .sortedByDescending { Files.getLastModifiedTime(it, NOFOLLOW_LINKS) }
                }
                others.drop(keep - 1).forEach { Files.deleteIfExists(it) }
            } catch (_: java.io.IOException) {
                throw LocalRotationException()
            }
            report
        } finally {
            Files.deleteIfExists(temp)
        }
    }
}
