package app.momently.data.vault

internal interface VaultStore {
    suspend fun read(path: String): ByteArray?
    suspend fun write(path: String, bytes: ByteArray, expected: ByteArray?)
}
