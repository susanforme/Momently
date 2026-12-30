package app.momently

import app.momently.data.openMediaLibrary
import app.momently.media.MediaLibrary
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions

private val networkStores = setOf(
    "nfs", "nfs4", "cifs", "smbfs", "smb3", "afpfs", "webdav", "davfs", "sshfs", "fuse.sshfs", "9p",
)

/** Only an absent override uses platform defaults. Invalid locations surface in LibraryHost. */
internal fun openDesktopLibrary(directory: String? = System.getenv("MOMENTLY_DATA_DIR")): MediaLibrary {
    if (directory == null) return DesktopLocation().open()
    val db = privateDatabase(directory)
    return withDirectoryLock(db.parent) { openMediaLibrary(db) }
}

internal fun privateDatabase(directory: String): Path {
    // Reject UNC shares (including device paths) before probing the filesystem.
    require(!directory.replace('\\', '/').startsWith("//"))
    val path = Path.of(directory)
    require(path.isAbsolute && path.parent != null && path == path.normalize())
    // Okio treats backslashes as separators even on Unix, where NIO permits them in filenames.
    require(path.fileSystem.separator == "\\" || '\\' !in directory)
    // Check the backing volume before creating anything. Cloud-sync folders can still look local.
    val ancestor = generateSequence(path) { it.parent }.first { !Files.notExists(it, NOFOLLOW_LINKS) }
    require(Files.getFileStore(ancestor).type().lowercase() !in networkStores)
    if ("posix" in path.fileSystem.supportedFileAttributeViews()) {
        val ownerOnly = PosixFilePermissions.fromString("rwx------")
        Files.createDirectories(path, PosixFilePermissions.asFileAttribute(ownerOnly))
        require(ownerOnly.containsAll(Files.getPosixFilePermissions(path, NOFOLLOW_LINKS)))
    } else {
        Files.createDirectories(path)
    }
    require(Files.isDirectory(path, NOFOLLOW_LINKS) && Files.isWritable(path))
    // Resolve parent aliases (e.g. /var on macOS) but never follow links for owned files.
    val home = path.toRealPath()
    require(home.fileSystem.separator == "\\" || '\\' !in home.toString())
    val database = home.resolve("momently.db")
    for (suffix in listOf("", "-journal", "-wal", "-shm", ".originals", ".cache", ".vault")) {
        val child = home.resolve("momently.db$suffix")
        if (Files.notExists(child, NOFOLLOW_LINKS)) continue
        require(!Files.isSymbolicLink(child) && child.toRealPath().parent == home)
        if (suffix.startsWith('.')) require(Files.isDirectory(child, NOFOLLOW_LINKS))
        else require(Files.isRegularFile(child, NOFOLLOW_LINKS))
    }
    return database
}
