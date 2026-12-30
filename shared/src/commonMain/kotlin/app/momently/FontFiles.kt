package app.momently

const val MAX_FONT_BYTES = 32 * 1024 * 1024

/** One private, device-local typeface. Never travels with library exports. */
interface FontFiles {
    suspend fun openFont(): ByteArray?
    suspend fun readFont(): ByteArray?
    suspend fun replaceFont(bytes: ByteArray)
    suspend fun removeFont()
}
