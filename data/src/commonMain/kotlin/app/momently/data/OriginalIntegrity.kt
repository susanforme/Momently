package app.momently.data

import app.momently.db.MomentlyDatabase
import okio.ByteString.Companion.toByteString

internal fun ByteArray.originalDigest(): String = toByteString().sha256().hex()

internal fun MomentlyDatabase.recordOriginal(key: String, bytes: ByteArray) {
    originalIntegrityQueries.recordOriginal(key, bytes.size.toLong(), bytes.originalDigest())
}

internal fun MomentlyDatabase.readOriginal(files: ArtworkFiles, key: String): ByteArray? {
    val bytes = files.read(true, key) ?: return null
    // Earlier file-backed imports have no reference digest. Do not trust a new one by default.
    val expected = originalIntegrityQueries.integrityByKey(key).executeAsOneOrNull() ?: return bytes
    return bytes.takeIf { it.size.toLong() == expected.byte_count && it.originalDigest() == expected.digest }
}
