package app.momently.data

import app.momently.media.MAX_ARTWORK_BYTES
import app.momently.media.ScreenshotDraft
import kotlin.uuid.Uuid
import okio.ByteString.Companion.encodeUtf8
import okio.FileSystem
import okio.IOException
import okio.Path

private const val UUID_PATTERN = "[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}"
private val gameKey = Regex(UUID_PATTERN)
private val managedPath = Regex(
    "screenshots/($UUID_PATTERN|[a-f0-9]{64})/(undated|[0-9]{4}/(0[1-9]|1[0-2]))/$UUID_PATTERN[.](png|jpg)",
)

internal class ScreenshotFiles(private val library: Path, private val fs: FileSystem = FileSystem.SYSTEM) {
    // Imported game IDs need not be UUIDs. Never interpret arbitrary IDs or file names as path components.
    private fun name(draft: ScreenshotDraft, bytes: ByteArray): String {
        val game = draft.gameId.takeIf { it.matches(gameKey) } ?: draft.gameId.encodeUtf8().sha256().hex()
        val date = draft.capturedAt?.take(7)?.replace('-', '/') ?: "undated"
        val extension = if (bytes[0] == 0xff.toByte()) "jpg" else "png"
        return "screenshots/$game/$date/${Uuid.random()}.$extension"
    }

    private fun file(relative: String, create: Boolean = false): Path {
        if (!managedPath.matches(relative)) throw IOException("Invalid screenshot key")
        fun directory(path: Path) {
            if (create && fs.metadataOrNull(path) == null) fs.createDirectory(path)
            val info = fs.metadataOrNull(path)
            if (info == null || !info.isDirectory || info.symlinkTarget != null) {
                throw IOException("Invalid screenshot directory")
            }
        }
        library.parent?.let { directory(it) }
        var folder = library
        directory(folder)
        for (part in relative.substringBeforeLast('/').split('/')) {
            folder /= part
            directory(folder)
        }
        return folder / relative.substringAfterLast('/')
    }

    fun previewKey(relative: String): String? = relative.takeIf { it.matches(managedPath) }
        ?.substringAfterLast('/')?.substringBeforeLast('.')

    private fun sizeOf(path: Path): Long? =
        fs.metadataOrNull(path)?.takeIf { it.isRegularFile && it.symlinkTarget == null }?.size

    fun size(relative: String): Long? = try {
        sizeOf(file(relative))
    } catch (_: IOException) {
        null
    }

    private fun verified(path: Path, count: Long, digest: String): ByteArray? {
        if (count !in 1L..MAX_ARTWORK_BYTES || sizeOf(path) != count) return null
        return fs.read(path) {
            if (request(count + 1)) null else readByteArray(count).takeIf { it.originalDigest() == digest }
        }
    }

    fun read(relative: String, count: Long, digest: String): ByteArray? = try {
        verified(file(relative), count, digest)
    } catch (_: IOException) {
        null
    }

    fun publish(draft: ScreenshotDraft, bytes: ByteArray, digest: String): String {
        val relative = name(draft, bytes)
        val target = file(relative, create = true)
        val temp = checkNotNull(target.parent) / ".${Uuid.random()}.partial"
        try {
            fs.write(temp, mustCreate = true) { write(bytes) }
            if (fs.metadataOrNull(file(relative)) != null || verified(temp, bytes.size.toLong(), digest) == null) {
                throw IOException("Screenshot verification failed")
            }
            fs.atomicMove(temp, target)
            return relative
        } finally {
            try {
                if (file(relative) == target && sizeOf(temp) != null) fs.delete(temp)
            } catch (_: IOException) {
                // Do not mask the original failure or walk through a replaced directory.
            }
        }
    }

    fun discard(relative: String) {
        try {
            val target = file(relative)
            if (sizeOf(target) != null) fs.delete(target)
        } catch (_: IOException) {
            // Rollback or a committed purge must never remove a link target.
        }
    }
}
