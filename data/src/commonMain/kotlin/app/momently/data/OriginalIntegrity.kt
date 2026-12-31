package app.momently.data

import app.momently.db.MomentlyDatabase
import okio.ByteString.Companion.toByteString

internal fun ByteArray.originalDigest(): String = toByteString().sha256().hex()

internal fun MomentlyDatabase.recordOriginal(key: String, bytes: ByteArray) {
    val digest = bytes.originalDigest()
    originalIntegrityQueries.recordOriginal(key, bytes.size.toLong(), digest)
    screenshotsQueries.inheritPrivacy(digest)
}

internal fun MomentlyDatabase.readOriginal(files: ArtworkFiles, key: String): ByteArray? {
    val bytes = files.read(true, key) ?: return null
    val expected = originalIntegrityQueries.integrityByKey(key).executeAsOneOrNull() ?: return null
    return bytes.takeIf { it.size.toLong() == expected.byte_count && it.originalDigest() == expected.digest }
}

// Exclude both active and soft-deleted screenshots, including a separate cover imported
// from the same bytes.
internal fun MomentlyDatabase.privateDigests(): Set<String> {
    val hashes = screenshotsQueries.allAssets().executeAsList().mapTo(mutableSetOf()) { it.digest }
    hashes += screenshotsQueries.privateDigests().executeAsList()
    for (row in enrichmentQueries.exportCovers().executeAsList()) {
        if (row.role != "SCREENSHOT" || row.art_source != "FILE") continue
        val key = checkNotNull(row.file_key)
        hashes += originalIntegrityQueries.integrityByKey(key).executeAsOne().digest
    }
    return hashes
}
