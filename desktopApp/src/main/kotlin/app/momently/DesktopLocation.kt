package app.momently

import app.momently.data.DesktopDirectoryLock
import app.momently.data.copyClosedLibrary
import app.momently.data.defaultDesktopDatabase
import app.momently.data.desktopWorkingDirectory
import app.momently.data.openMediaLibrary
import app.momently.media.MediaLibrary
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

private data class Selection(val active: Folder?, val pending: Folder? = null)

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
            require(input.readUTF() == "Momently.Location.1")
            fun folder() = if (input.readBoolean()) Folder(Path.of(input.readUTF()), input.readUTF()) else null
            Selection(folder(), folder()).also { require(input.read() == -1) }
        }
    }

    private fun save(next: Selection) {
        val temp = Files.createTempFile(pointer.parent, "location-", ".tmp")
        try {
            FileChannel.open(temp, WRITE, NOFOLLOW_LINKS).use { channel ->
                val output = DataOutputStream(Channels.newOutputStream(channel))
                output.writeUTF("Momently.Location.1")
                for (folder in listOf(next.active, next.pending)) {
                    output.writeBoolean(folder != null)
                    if (folder != null) {
                        output.writeUTF(folder.path.toString())
                        output.writeUTF(folder.identity)
                    }
                }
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
            save(selection.copy(pending = pending))
            status.value = DesktopMoveStatus(pending?.path)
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
            pointer = control.resolve("current")
            selection = read()
            val active = selection.active
            val source = if (active == null) {
                if (selection.pending == null) Files.createDirectories(original.parent)
                original.parent.toRealPath().resolve(original.fileName)
            } else privateDatabase(active.checked().toString())
            if (active != null || selection.pending != null) require(Files.isRegularFile(source, NOFOLLOW_LINKS))
            val live = withDirectoryLock(source.parent) {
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
        // Consume before copying. An interrupted move never retries against a partially filled destination.
        try {
            save(selection.copy(pending = null))
            val destination = pending.checked().resolve("momently.db")
            val reopened = withDirectoryLock(pending.checked(), reserveEmpty = true) { lock ->
                runBlocking { copyClosedLibrary(source, destination, lock) }
                val db = privateDatabase(pending.checked().toString())
                require(Files.isRegularFile(db, NOFOLLOW_LINKS))
                val library = openCopy(db)
                try {
                    library.rebuildSearchIndex()
                    save(Selection(pending))
                    library
                } catch (failure: Throwable) {
                    library.close()
                    throw failure
                }
            }
            status.value = DesktopMoveStatus(outcome = MoveOutcome.OPENED_COPY)
            return reopened
        } catch (_: Exception) {
            val original = fallback()
            status.value = DesktopMoveStatus(selection.pending?.path, MoveOutcome.KEPT_SOURCE)
            return original
        }
    }
}
