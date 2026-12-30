package app.momently

import app.momently.media.MAX_ARTWORK_BYTES
import app.momently.media.MAX_BACKUP_BYTES
import java.awt.EventQueue
import java.awt.FileDialog
import java.awt.Frame
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

class DesktopBackupFiles(private val owner: Frame) : BackupFiles {
    private suspend fun select(mode: Int, extension: String = ExportFormat.JSON.extension): Path? = suspendCancellableCoroutine { continuation ->
        // Enter the modal AWT loop after Compose has released the current input dispatch.
        EventQueue.invokeLater {
            if (!continuation.isActive) return@invokeLater
            continuation.resumeWith(runCatching {
                if (!owner.isShowing) return@runCatching null
                val dialog = FileDialog(owner, "Momently", mode)
                try {
                    continuation.invokeOnCancellation {
                        // A visible dialog runs a nested event loop; never dispose it off the EDT.
                        EventQueue.invokeLater { if (dialog.isDisplayable) dialog.dispose() }
                    }
                    if (!continuation.isActive) return@runCatching null
                    if (mode == FileDialog.SAVE) {
                        val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
                        dialog.file = "Momently-$stamp.$extension"
                    }
                    dialog.isVisible = true
                    dialog.files.singleOrNull()?.toPath()
                } finally {
                    dialog.dispose()
                }
            })
        }
    }

    override suspend fun saveImage(bytes: ByteArray): Boolean =
        saveDesktopOriginal(bytes) { extension -> select(FileDialog.SAVE, extension) }

    override suspend fun openImage(): ByteArray? {
        val path = select(FileDialog.LOAD) ?: return null
        return withContext(Dispatchers.IO) { readDocument(path, MAX_ARTWORK_BYTES) }
    }

    override suspend fun open(): String? {
        val path = select(FileDialog.LOAD) ?: return null
        return withContext(Dispatchers.IO) { readBackup(path) }
    }

    override suspend fun save(text: String, format: ExportFormat): Boolean {
        val path = select(FileDialog.SAVE, format.extension) ?: return false
        withContext(Dispatchers.IO) { writeBackup(path, text) { ensureActive() } }
        return true
    }
}

internal suspend fun saveDesktopOriginal(
    bytes: ByteArray,
    choose: suspend (String) -> Path?,
): Boolean = withContext(Dispatchers.IO) {
    require(bytes.size in 1..MAX_ARTWORK_BYTES)
    val snapshot = bytes.copyOf()
    val path = choose(originalExtension(snapshot)) ?: return@withContext false
    ensureActive()
    writeDocument(path, snapshot, MAX_ARTWORK_BYTES) { ensureActive() }
    true
}

internal fun readBackup(path: Path): String =
    readDocument(path, MAX_BACKUP_BYTES).decodeToString(throwOnInvalidSequence = true)

private fun readDocument(path: Path, maxBytes: Int): ByteArray {
    require(Files.isRegularFile(path) && Files.size(path) in 1L..maxBytes.toLong())
    val bytes = Files.newInputStream(path).use { it.readNBytes(maxBytes + 1) }
    require(bytes.size in 1..maxBytes)
    return bytes
}

internal fun writeBackup(path: Path, json: String, checkActive: () -> Unit = {}) {
    writeDocument(path, json.encodeToByteArray(throwOnInvalidSequence = true), MAX_BACKUP_BYTES, checkActive)
}

private fun writeDocument(path: Path, bytes: ByteArray, limit: Int, checkActive: () -> Unit) {
    require(bytes.size in 1..limit)
    val temp = Files.createTempFile(path.toAbsolutePath().parent, ".momently-", ".part")
    try {
        Files.write(temp, bytes)
        check(readDocument(temp, limit).contentEquals(bytes))
        checkActive()
        // Never replace an existing file, even on a name collision.
        Files.move(temp, path)
    } finally {
        Files.deleteIfExists(temp)
    }
}
