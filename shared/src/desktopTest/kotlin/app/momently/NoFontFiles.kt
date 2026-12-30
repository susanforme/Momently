package app.momently

internal object NoFontFiles : FontFiles {
    override suspend fun openFont(): ByteArray? = error("Unexpected font picker")
    override suspend fun readFont(): ByteArray? = null
    override suspend fun replaceFont(bytes: ByteArray) = error("Unexpected font write")
    override suspend fun removeFont() = error("Unexpected font removal")
}
