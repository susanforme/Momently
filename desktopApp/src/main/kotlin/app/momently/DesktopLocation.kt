package app.momently

import app.momently.data.DesktopDirectoryLock
import app.momently.data.copyClosedLibrary
import app.momently.data.defaultDesktopDatabase
import app.momently.data.desktopWorkingDirectory
import app.momently.data.openMediaLibrary
import app.momently.media.MediaLibrary
import app.momently.media.MediaKind
import app.momently.media.SearchFilter
import kotlinx.coroutines.flow.first
import app.momently.data.reattachDesktopScreenshots
import app.momently.data.stageDesktopRecovery
import app.momently.media.BackupVault
import app.momently.media.VaultSettings
import app.momently.media.VaultVersion
import kotlinx.coroutines.ensureActive
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.*
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Hold the advisory lock for the complete connection lifetime, including migration and validation. */
internal fun withDirectoryLock(
    directory: Path, reserveEmpty: Boolean = false, open: (DesktopDirectoryLock) -> MediaLibrary,
): MediaLibrary {
    val lock = DesktopDirectoryLock.acquire(directory, reserveEmpty)
    try {
        val library = open(lock)
        return object : MediaLibrary by library {
            private val closed = AtomicBoolean()
            override fun close() {
                if (closed.compareAndSet(false, true)) {
                    try { library.close() } finally { lock.close() }
                }
            }
        }
    } catch (failure: Throwable) {
        lock.close()
        throw failure
    }
}

private data class Folder(val path: Path, val identity: String) {
    fun checked(): Path {
        require(path.isAbsolute && path.parent != null && path == path.normalize())
        require(!path.toString().replace('\\', '/').startsWith("//"))
        require(at(path) == this)
        return path
    }

    companion object {
        fun at(path: Path): Folder {
            val attrs = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
            require(attrs.isDirectory && !attrs.isSymbolicLink && path == path.toRealPath())
            // Reject a replacement folder at the same path between consent and restart.
            return Folder(path, attrs.fileKey()?.toString() ?: attrs.creationTime().toString())
        }
    }
}

private data class Selection(val active: Folder?, val pending: Folder? = null, val recovery: String? = null)

/** Location changes use one atomic pointer. The old database and its originals are never overwritten. */
internal class DesktopLocation(
    private val initial: () -> Path = ::defaultDesktopDatabase,
    private val openInitial: () -> MediaLibrary = { openMediaLibrary() },
    private val openCopy: (Path) -> MediaLibrary = { openMediaLibrary(it) },
) : DesktopMove {
    override val status = MutableStateFlow(DesktopMoveStatus())
    private val mutex = Mutex()
    private var connected: MediaLibrary? = null
    private lateinit var pointer: Path
    private var selection = Selection(null)

    private fun read(): Selection {
        if (Files.notExists(pointer, NOFOLLOW_LINKS)) {
            check(Files.notExists(pointer.resolveSibling("relocated"), NOFOLLOW_LINKS))
            return Selection(null)
        }
        require(Files.isRegularFile(pointer, NOFOLLOW_LINKS) && Files.size(pointer) in 1..262144)
        return DataInputStream(Files.newInputStream(pointer, NOFOLLOW_LINKS)).use { input ->
            val format = input.readUTF()
            require(format == "Momently.Location.1" || format == "Momently.Location.2")
            fun folder() = if (input.readBoolean()) Folder(Path.of(input.readUTF()), input.readUTF()) else null
            val active = folder()
            val pending = folder()
            val recovery = if (format == "Momently.Location.2") {
                require(pending != null && pending.path != active?.path)
                require(pending.path.parent == pointer.parent &&
                    pending.path.fileName.toString().matches(Regex("restored-[0-9]+")))
                input.readUTF().also { require(it.matches(Regex("[a-f0-9]{64}"))) }
            } else null
            Selection(active, pending, recovery).also { require(input.read() == -1) }
        }
    }

    private fun save(next: Selection) {
        val temp = Files.createTempFile(pointer.parent, "location-", ".tmp")
        try {
            FileChannel.open(temp, WRITE, NOFOLLOW_LINKS).use { channel ->
                val output = DataOutputStream(Channels.newOutputStream(channel))
                output.writeUTF(if (next.recovery == null) "Momently.Location.1" else "Momently.Location.2")
                for (folder in listOf(next.active, next.pending)) {
                    output.writeBoolean(folder != null)
                    if (folder != null) {
                        output.writeUTF(folder.path.toString())
                        output.writeUTF(folder.identity)
                    }
                }
                next.recovery?.let(output::writeUTF)
                output.flush()
                channel.force(true)
            }
            if (next.active != null) {
                // Refuse the old default if a later startup loses the active pointer.
                val marker = pointer.resolveSibling("relocated")
                if (Files.notExists(marker, NOFOLLOW_LINKS)) Files.createFile(marker)
                require(Files.isRegularFile(marker, NOFOLLOW_LINKS))
            }
            Files.move(temp, pointer, ATOMIC_MOVE, REPLACE_EXISTING)
            selection = next
        } catch (failure: Throwable) {
            runCatching { Files.deleteIfExists(temp) }
            throw failure
        }
    }

    suspend fun rollback(vault: BackupVault, settings: VaultSettings, version: VaultVersion, head: String) =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                check(checkNotNull(connected).backup.vault === vault)
                check(selection.pending == null && read() == selection)
                val folder = Folder.at(Files.createTempDirectory(pointer.parent, "restored-"))
                var digest: String? = null
                try {
                    vault.stageDesktopRecovery(settings, version, head, folder.checked().resolve("momently.db")) {
                        digest = recoveryDigest(folder.checked())
                    }
                    ensureActive()
                    check(read() == selection)
                    save(selection.copy(pending = folder, recovery = checkNotNull(digest)))
                } catch (failure: Throwable) {
                    runCatching { discardStage(folder.checked(), digest) }.onFailure {
                        status.value = DesktopMoveStatus(leftover = folder.path)
                        failure.addSuppressed(it)
                    }
                    throw failure
                }
                status.value = DesktopMoveStatus(folder.path, rollback = true)
            }
        }

    override suspend fun request(target: Path?) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val library = checkNotNull(connected)
            check(read() == selection)
            val pending = target?.let {
                check(selection.pending == null)
                val check = checkNotNull(library.backup.desktopWorkingDirectory()).inspect(it)
                require(check.issue == null && check.target == it)
                Folder.at(it)
            }
            val old = selection
            save(Selection(old.active, pending))
            val leftover = if (old.recovery != null) {
                val folder = checkNotNull(old.pending)
                runCatching { discardStage(folder.checked(), old.recovery) }.exceptionOrNull()?.let { folder.path }
            } else null
            status.value = DesktopMoveStatus(pending?.path, leftover = leftover)
        }
    }

    fun open(): MediaLibrary {
        val original = initial()
        // Keep the pointer outside the default library so the old folder can be archived.
        val control = original.parent.resolveSibling(".${original.parent.fileName}.location")
        if ("posix" in control.fileSystem.supportedFileAttributeViews()) {
            val owner = PosixFilePermissions.fromString("rwx------")
            Files.createDirectories(control, PosixFilePermissions.asFileAttribute(owner))
            require(Files.getPosixFilePermissions(control, NOFOLLOW_LINKS) == owner)
        } else Files.createDirectories(control)
        require(Files.isDirectory(control, NOFOLLOW_LINKS))
        return withDirectoryLock(control) {
            pointer = control.toRealPath().resolve("current")
            selection = read()
            val active = selection.active
            val source = if (active == null) {
                if (selection.pending == null) {
                    if ("posix" in original.fileSystem.supportedFileAttributeViews()) {
                        val owner = PosixFilePermissions.fromString("rwx------")
                        Files.createDirectories(original.parent, PosixFilePermissions.asFileAttribute(owner))
                    } else Files.createDirectories(original.parent)
                }
                original.parent.toRealPath().resolve(original.fileName)
            } else privateDatabase(active.checked().toString())
            val live = withDirectoryLock(source.parent) {
                if (active != null || selection.pending != null) {
                    require(Files.isRegularFile(source, NOFOLLOW_LINKS) && Files.size(source) > 0)
                    // The schema helper initializes an empty file. A previously selected library must exist.
                    java.sql.DriverManager.getConnection("jdbc:sqlite:${source.toUri().toASCIIString()}?mode=ro").use { db ->
                        db.createStatement().use { statement ->
                            statement.executeQuery("PRAGMA user_version").use { rows ->
                                check(rows.next() && rows.getLong(1) > 0)
                            }
                        }
                    }
                }
                start(source) { if (active == null) openInitial() else openCopy(source) }
            }
            connected = live
            object : MediaLibrary by live {
                override fun close() = runBlocking {
                    mutex.withLock {
                        if (connected === live) {
                            connected = null
                            live.close()
                        }
                    }
                }
            }
        }
    }

    private fun start(source: Path, fallback: () -> MediaLibrary): MediaLibrary {
        val pending = selection.pending ?: return fallback()
        val digest = selection.recovery
        // Consume before copying. An interrupted move never retries against a partially filled destination.
        try {
            save(Selection(selection.active))
            val destination = pending.checked().resolve("momently.db")
            var unmatched = 0
            val reopened = withDirectoryLock(pending.checked(), reserveEmpty = digest == null) { lock ->
                if (digest == null) {
                    runBlocking { copyClosedLibrary(source, destination, lock) }
                } else {
                    check(recoveryDigest(pending.checked()) == digest)
                    // Snapshot the latest committed edits, including those made after approval.
                    val safety = Files.createTempDirectory(pointer.parent, "safety-")
                    DesktopDirectoryLock.acquire(safety, reserveEmpty = true).use { reserved ->
                        val snapshot = safety.resolve("momently.db")
                        runBlocking {
                            copyClosedLibrary(source, snapshot, reserved)
                            check(recoveryDigest(pending.checked()) == digest)
                            unmatched = reattachDesktopScreenshots(snapshot, destination)
                        }
                    }
                }
                val db = privateDatabase(pending.checked().toString())
                require(Files.isRegularFile(db, NOFOLLOW_LINKS))
                val library = openCopy(db)
                try {
                    library.rebuildSearchIndex()
                    if (digest != null) {
                        runBlocking { library.searchPage("", SearchFilter(kinds = MediaKind.entries.toSet()), 1).first() }
                    }
                    save(Selection(pending))
                    library
                } catch (failure: Throwable) {
                    library.close()
                    throw failure
                }
            }
            status.value = if (digest == null) DesktopMoveStatus(outcome = MoveOutcome.OPENED_COPY)
                else DesktopMoveStatus(outcome = MoveOutcome.RESTORED, unmatched = unmatched)
            return reopened
        } catch (_: Exception) {
            val original = fallback()
            status.value = DesktopMoveStatus(selection.pending?.path,
                if (digest == null) MoveOutcome.KEPT_SOURCE else MoveOutcome.ROLLBACK_FAILED,
                rollback = selection.recovery != null,
                leftover = pending.path.takeIf { digest != null && selection.pending == null })
            return original
        }
    }
}
