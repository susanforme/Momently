package app.momently

enum class ExportFormat(val extension: String, val mimeType: String) {
    JSON("json", "application/json"),
    CSV("csv", "text/csv"),
}

/** User-selected documents. Cancellation is distinct from I/O failure. */
interface BackupFiles {
    suspend fun save(text: String, format: ExportFormat = ExportFormat.JSON): Boolean
    suspend fun open(): String?
    suspend fun openImage(): ByteArray?
}
