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
    private val library = originals.toPath()
    private val downloads = cache.toPath() / "downloads"
    private val previews = cache.toPath() / "thumbs-480-v1"

    private fun Path.asset(key: String): Path = this / Uuid.parse(key).toString()

    private fun write(folder: Path, key: String, bytes: ByteArray) {
        val target = folder.asset(key)
        fs.createDirectories(folder)
        val temp = folder / ".${Uuid.random()}.partial"
        try {
            fs.write(temp, mustCreate = true) { write(bytes) }
            fs.atomicMove(temp, target)
        } finally {
            discard(temp)
        }
    }

    fun save(local: Boolean, bytes: ByteArray): String {
        val key = Uuid.random().toString()
        write(if (local) library else downloads, key, bytes)
        return key
    }

    fun saveThumbnail(key: String, bytes: ByteArray) = write(previews, key, bytes)

    private fun path(local: Boolean, key: String) = (if (local) library else downloads).asset(key)

    fun read(local: Boolean, key: String, preview: Boolean = false): ByteArray? = try {
        val original = path(local, key)
        if (preview && !fs.exists(original)) null
        else fs.read(if (preview) previews.asset(key) else original) {
            if (request(MAX_ARTWORK_BYTES + 1L)) null else readByteArray().takeIf { it.isNotEmpty() }
        }
    } catch (_: IOException) {
        // System cache reclamation can race an open.
        null
    }

    private fun discard(path: Path) {
        try {
            fs.delete(path)
        } catch (_: Exception) {
            // Never undo a committed replacement or sign-out. Storage settings flag unindexed files.
        }
    }

    fun discardThumbnail(key: String) = discard(previews.asset(key))

    fun remove(local: Boolean, key: String) {
        discardThumbnail(key)
        discard(path(local, key))
    }

    private fun entries(folder: Path): List<Path> {
        val info = fs.metadataOrNull(folder) ?: return emptyList()
        if (!info.isDirectory || info.symlinkTarget != null) throw IOException("Invalid artwork directory")
        return fs.list(folder)
    }

    fun usage(downloadKeys: Set<String>, previewKeys: Set<String>): ArtworkUsage {
        var pending = false
        fun size(folder: Path, keys: Set<String>? = null): Long = entries(folder).sumOf { entry ->
            if (keys != null && entry.name !in keys) pending = true
            fs.metadataOrNull(entry)?.takeIf { it.isRegularFile }?.size ?: 0L
        }
        return ArtworkUsage(size(library), size(downloads, downloadKeys), size(previews, previewKeys), pending)
    }

    fun clearCache() {
        // Try both directories even when one is inaccessible. Never follow a directory link.
        var failed = false
        for (folder in listOf(downloads, previews)) {
            try {
                for (entry in entries(folder)) {
                    try {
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
