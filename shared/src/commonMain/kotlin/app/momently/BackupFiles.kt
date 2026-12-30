package app.momently

enum class ExportFormat(val extension: String, val mimeType: String) {
    JSON("json", "application/json"),
    CSV("csv", "text/csv"),
    XLSX("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
}

/** User-selected documents. Cancellation is distinct from I/O failure. */
interface BackupFiles : FontFiles {
    suspend fun save(text: String, format: ExportFormat = ExportFormat.JSON): Boolean
    suspend fun saveWorkbook(bytes: ByteArray): Boolean = false
    suspend fun open(): String?
    suspend fun openImage(): ByteArray?
    suspend fun saveImage(bytes: ByteArray): Boolean
}

/** Validate size, dimensions and format before opening a platform document picker. */
fun originalExtension(bytes: ByteArray): String {
    app.momently.media.inspectArtwork(bytes)
    return if (bytes.first() == 0xff.toByte()) "jpg" else "png"
}
