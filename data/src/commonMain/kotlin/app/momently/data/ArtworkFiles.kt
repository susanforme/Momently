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
        } catch (_: IOException) {
            // A committed replacement must never be rolled back after its predecessor is unlinked.
        }
    }

    fun discardThumbnail(key: String) = discard(previews.asset(key))

    fun remove(local: Boolean, key: String) {
        discardThumbnail(key)
        discard(path(local, key))
    }

    fun usage(): ArtworkUsage {
        fun size(folder: Path): Long = fs.listOrNull(folder).orEmpty().sumOf { entry ->
            fs.metadataOrNull(entry)?.takeIf { it.isRegularFile }?.size ?: 0L
        }
        return ArtworkUsage(size(library), size(downloads), size(previews))
    }

    fun clearCache() {
        for (folder in listOf(downloads, previews)) {
            fs.listOrNull(folder)?.forEach { fs.delete(it) }
        }
    }
}
