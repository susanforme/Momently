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
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

class DesktopBackupFiles(private val owner: Frame) : BackupFiles {
    private suspend fun select(mode: Int): Path? = suspendCancellableCoroutine { continuation ->
        // Enter the modal AWT loop after Compose has released the current input dispatch.
        EventQueue.invokeLater {
            if (!continuation.isActive) return@invokeLater
            continuation.resumeWith(runCatching { showDialog(mode) })
        }
    }

    private fun showDialog(mode: Int): Path? {
        val dialog = FileDialog(owner, "Momently", mode)
        try {
            if (mode == FileDialog.SAVE) {
                val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
                dialog.file = "Momently-$stamp.json"
            }
            dialog.isVisible = true
            return dialog.files.singleOrNull()?.toPath()
        } finally {
            dialog.dispose()
        }
    }

    override suspend fun openImage(): ByteArray? {
        val path = select(FileDialog.LOAD) ?: return null
        return withContext(Dispatchers.IO) { readDocument(path, MAX_ARTWORK_BYTES) }
    }

    override suspend fun open(): String? {
        val path = select(FileDialog.LOAD) ?: return null
        return withContext(Dispatchers.IO) { readBackup(path) }
    }

    override suspend fun save(json: String): Boolean {
        val path = select(FileDialog.SAVE) ?: return false
        withContext(Dispatchers.IO) { writeBackup(path, json) }
        return true
    }
}

internal fun readBackup(path: Path): String =
    readDocument(path, MAX_BACKUP_BYTES).decodeToString(throwOnInvalidSequence = true)

private fun readDocument(path: Path, maxBytes: Int): ByteArray {
    require(Files.isRegularFile(path) && Files.size(path) in 1L..maxBytes.toLong())
    val bytes = Files.newInputStream(path).use { it.readNBytes(maxBytes + 1) }
    require(bytes.size in 1..maxBytes)
    return bytes
}

internal fun writeBackup(path: Path, json: String) {
    val bytes = json.encodeToByteArray()
    require(bytes.size in 1..MAX_BACKUP_BYTES)
    val temp = Files.createTempFile(path.toAbsolutePath().parent, ".momently-", ".part")
    try {
        Files.write(temp, bytes)
        check(readBackup(temp) == json)
        // Never replace an existing backup or the live library, even on a name collision.
        Files.move(temp, path)
    } finally {
        Files.deleteIfExists(temp)
    }
}
