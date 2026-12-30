package app.momently.data

import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.*
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** Keep one channel per physical directory. Closing a second channel can release POSIX process locks. */
class DesktopDirectoryLock private constructor(
    internal val path: Path,
    private val channel: FileChannel,
    private val created: BasicFileAttributes?,
) : AutoCloseable {
    private val closed = AtomicBoolean()

    internal fun reserved(folder: Path): Path {
        check(!closed.get() && created != null && path.parent == folder && unchanged(created))
        return path
    }

    private fun unchanged(original: BasicFileAttributes): Boolean {
        val now = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        return now.isRegularFile && now.size() == 0L && original.fileKey() == now.fileKey() &&
            (original.fileKey() != null || original.creationTime() == now.creationTime())
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            try {
                // Only remove our reservation for an aborted copy. Leave normal lock files in place.
                val original = created
                if (original != null && Files.notExists(path.resolveSibling("momently.db"), NOFOLLOW_LINKS)) {
                    runCatching { if (unchanged(original)) Files.delete(path) }
                }
            } finally {
                try { channel.close() } finally { inUse.remove(path) }
            }
        }
    }

    companion object {
        private val inUse = ConcurrentHashMap.newKeySet<Path>()

        fun acquire(directory: Path, reserveEmpty: Boolean = false): DesktopDirectoryLock {
            val home = directory.toRealPath()
            require(Files.isDirectory(directory, NOFOLLOW_LINKS))
            val file = home.resolve(".momently.lock")
            check(inUse.add(file)) { "Library already open" }
            try {
                val channel = FileChannel.open(file, WRITE, if (reserveEmpty) CREATE_NEW else CREATE, NOFOLLOW_LINKS)
                try {
                    checkNotNull(channel.tryLock()) { "Library already open" }
                    val created = if (reserveEmpty) {
                        Files.readAttributes(file, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
                    } else null
                    return DesktopDirectoryLock(file, channel, created)
                } catch (failure: Throwable) {
                    channel.close()
                    throw failure
                }
            } catch (failure: Throwable) {
                inUse.remove(file)
                throw failure
            }
        }
    }
}
