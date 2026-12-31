package app.momently.data

import app.momently.media.MAX_ARTWORK_BYTES
import app.momently.media.ArtworkUsage
import kotlin.uuid.Uuid
import okio.FileSystem
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath

/** Keys are generated internally. Neither provider URLs nor media IDs become file names. */
internal class ArtworkFiles(originals: String, cache: String) {
    private val fs = FileSystem.SYSTEM
    internal val library = originals.toPath()
    private val cacheRoot = cache.toPath()
    private val legacyDownloads = cacheRoot / "downloads"
    private val previews = cacheRoot / "thumbs-480-v1"
    // Keep saved images out of OS-reclaimable cache storage, separate from user originals.
    private val retained = library / "saved-images"

    private fun Path.asset(key: String): Path = this / Uuid.parse(key).toString()

    // Check app-managed directories separately. A link in the middle of a path would
    // otherwise be followed even when metadata for its final component is safe.
    private fun directoryExists(folder: Path): Boolean {
        val root = if (folder == library || folder == retained) library else cacheRoot
        fun directory(path: Path): Boolean {
            val info = fs.metadataOrNull(path) ?: return false
            if (info.symlinkTarget != null || !info.isDirectory) throw IOException("Invalid artwork directory")
            return true
        }
        root.parent?.let { if (!directory(it)) return false }
        return directory(root) && (folder == root || directory(folder))
    }

    private fun regularSize(path: Path): Long? {
        val info = fs.metadataOrNull(path) ?: return null
        if (info.symlinkTarget != null || !info.isRegularFile) throw IOException("Invalid artwork file")
        return info.size ?: throw IOException("Unknown artwork size")
    }

    private fun write(folder: Path, key: String, bytes: ByteArray) {
        val target = folder.asset(key)
        if (!directoryExists(folder)) fs.createDirectories(folder)
        if (!directoryExists(folder)) throw IOException("Missing artwork directory")
        regularSize(target)
        val temp = folder / ".${Uuid.random()}.partial"
        try {
            fs.write(temp, mustCreate = true) { write(bytes) }
            if (!directoryExists(folder) || regularSize(temp) != bytes.size.toLong()) {
                throw IOException("Incomplete artwork write")
            }
            regularSize(target)
            fs.atomicMove(temp, target)
        } finally {
            discard(temp)
        }
    }

    fun save(local: Boolean, bytes: ByteArray): String {
        val key = Uuid.random().toString()
        write(if (local) library else retained, key, bytes)
        return key
    }

    fun retainDownload(key: String, size: Long): Boolean {
        val bytes = readFile(legacyDownloads, key) ?: return readFile(retained, key)?.size?.toLong() == size
        if (bytes.size.toLong() != size) return false
        return try {
            write(retained, key, bytes)
            discard(legacyDownloads.asset(key))
            true
        } catch (_: IOException) {
            // Leave the old download readable and retry on the next open.
            false
        }
    }

    fun saveThumbnail(key: String, bytes: ByteArray) = write(previews, key, bytes)

    private fun path(local: Boolean, key: String) = (if (local) library else retained).asset(key)

    fun hasDownload(key: String): Boolean {
        fun exists(folder: Path) =
            directoryExists(folder) && (regularSize(folder.asset(key)) ?: 0L) in 1L..MAX_ARTWORK_BYTES
        return try { exists(retained) || exists(legacyDownloads) } catch (_: IOException) { false }
    }

    fun readThumbnail(key: String): ByteArray? = readFile(previews, key)

    fun read(local: Boolean, key: String, preview: Boolean = false): ByteArray? =
        if (local) readFile(library, key, preview)
        else readFile(retained, key, preview) ?: readFile(legacyDownloads, key, preview)

    private fun readFile(folder: Path, key: String, preview: Boolean = false): ByteArray? {
        return try {
            if (!directoryExists(folder)) return null
            val original = folder.asset(key)
            val size = regularSize(original) ?: return null
            if (size !in 1L..MAX_ARTWORK_BYTES) return null
            if (preview) return readThumbnail(key)
            fs.read(original) {
                if (request(size + 1L)) null else readByteArray().takeIf { it.size.toLong() == size }
            }
        } catch (_: IOException) {
            // System cache reclamation can race an open.
            null
        }
    }

    private fun discard(path: Path) {
        try {
            if (directoryExists(checkNotNull(path.parent)) && regularSize(path) != null) fs.delete(path)
        } catch (_: Exception) {
            // Never undo a committed replacement or sign-out. Storage settings flag unindexed files.
        }
    }

    fun discardThumbnail(key: String) = discard(previews.asset(key))

    fun remove(local: Boolean, key: String) {
        discardThumbnail(key)
        discard(path(local, key))
        if (!local) discard(legacyDownloads.asset(key))
    }

    private fun entries(folder: Path): List<Path> {
        return if (directoryExists(folder)) fs.list(folder) else emptyList()
    }

    fun originalSizes(): Map<String, Long> {
        val originals = try { entries(library) } catch (_: IOException) { return emptyMap() }
        return buildMap {
            for (entry in originals) {
                if (entry == retained) continue
                val size = try { regularSize(entry) } catch (_: IOException) { null }
                if (size != null) put(entry.name, size)
            }
        }
    }

    fun usage(originalBytes: Long, downloadKeys: Set<String>, previewKeys: Set<String>): ArtworkUsage {
        var pending = false
        fun size(folder: Path, keys: Set<String>): Long = entries(folder).sumOf { entry ->
            val metadata = fs.metadataOrNull(entry) ?: return@sumOf 0L
            val regular = metadata.isRegularFile && metadata.symlinkTarget == null
            if (!regular || entry.name !in keys) pending = true
            if (regular) metadata.size ?: 0L else 0L
        }
        // A missing or linked originals root must still allow reporting unavailable imports.
        val readable = try { directoryExists(library) } catch (_: IOException) {
            pending = true
            false
        }
        val savedBytes = if (readable) size(retained, downloadKeys) else 0L
        val downloaded = size(legacyDownloads, downloadKeys) + savedBytes
        return ArtworkUsage(originalBytes, downloaded, size(previews, previewKeys), pending)
    }

    fun clearCache() {
        // Try all directories even when one is inaccessible. Never follow a directory link.
        var failed = false
        for (folder in listOf(legacyDownloads, previews, retained)) {
            try {
                for (entry in entries(folder)) {
                    try {
                        if (folder == retained) {
                            val key = entry.name.removePrefix(".").removeSuffix(".partial")
                            if (runCatching { Uuid.parse(key).toString() }.getOrNull() != key) {
                                failed = true
                                continue
                            }
                        }
                        if (!directoryExists(folder) || fs.metadataOrNull(entry)?.symlinkTarget != null) {
                            failed = true
                            continue
                        }
                        fs.delete(entry)
                    } catch (_: IOException) {
                        failed = true
                    }
                }
            } catch (_: IOException) {
                failed = true
            }
        }
        if (failed) throw IOException("Incomplete artwork cleanup")
    }
}
