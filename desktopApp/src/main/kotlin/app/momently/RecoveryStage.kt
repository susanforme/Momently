package app.momently

import app.momently.data.DesktopDirectoryLock
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.security.MessageDigest

/** Bind consent to the exact standalone SQLite image and every included original. */
internal fun recoveryDigest(folder: Path): String = inventory(folder) { _, _ -> }

private fun inventory(folder: Path, visit: (Path, BasicFileAttributes) -> Unit): String {
    val db = privateDatabase(folder.toString())
    require(db.parent == folder && Files.isRegularFile(db, NOFOLLOW_LINKS))
    val originals = folder.resolve("momently.db.originals")
    val marker = folder.resolve(".momently.lock")
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(128 * 1024)
    Files.walk(folder).use { stream ->
        for (path in stream.sorted().iterator()) {
            if (path == folder) continue
            if (path == marker) {
                check(Files.isRegularFile(path, NOFOLLOW_LINKS) && Files.size(path) == 0L)
                continue
            }
            require(path == db || path.startsWith(originals))
            val attributes = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
            visit(path, attributes)
            digest.update(folder.relativize(path).toString().encodeToByteArray())
            digest.update(0)
            if (attributes.isDirectory) {
                digest.update(1)
                continue
            }
            require(Files.isRegularFile(path, NOFOLLOW_LINKS))
            if ("unix" in path.fileSystem.supportedFileAttributeViews()) {
                require((Files.getAttribute(path, "unix:nlink", NOFOLLOW_LINKS) as Number).toLong() == 1L)
            }
            digest.update(2)
            val file = MessageDigest.getInstance("SHA-256")
            Files.newInputStream(path, NOFOLLOW_LINKS).use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    file.update(buffer, 0, read)
                }
            }
            digest.update(file.digest())
        }
    }
    return digest.digest().toHexString()
}

/** Never recursively delete a pending path. New or modified files must survive cancellation. */
internal fun discardStage(folder: Path, expected: String?) {
    if (expected == null) {
        Files.delete(folder) // Only succeeds for an empty staging directory.
        return
    }
    val marker = folder.resolve(".momently.lock")
    DesktopDirectoryLock.acquire(folder).use {
        val entries = mutableListOf<Pair<Path, BasicFileAttributes>>()
        check(inventory(folder) { path, attrs -> entries.add(path to attrs) } == expected)
        for ((path, before) in entries.asReversed()) {
            check(path.toRealPath() == path)
            val now = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
            check(now.fileKey() == before.fileKey() && now.creationTime() == before.creationTime())
            if (!before.isDirectory) check(now.size() == before.size() && now.lastModifiedTime() == before.lastModifiedTime())
            Files.delete(path)
        }
        Files.delete(marker)
    }
    Files.delete(folder)
}
