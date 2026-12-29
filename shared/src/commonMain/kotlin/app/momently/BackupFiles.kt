package app.momently

/** User-selected documents. Cancellation is distinct from I/O failure. */
interface BackupFiles {
    suspend fun save(json: String): Boolean
    suspend fun open(): String?
    suspend fun openImage(): ByteArray?
}
