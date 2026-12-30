package app.momently.data.vault

import app.momently.data.*
import app.momently.media.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.Buffer

/** Explicit, additive exchange. Remote absence is never a delete instruction. */
@Serializable
private data class Slot(val kind: MediaKind, val owner: String, val role: ArtworkRole) {
    val ref get() = MediaRef(kind, owner)
    init { require(role != ArtworkRole.SCREENSHOT && owner.isNotBlank()) }
}

@Serializable
private data class Original(val slot: Slot, val digest: String, val chunks: List<String>)

@Serializable
private data class Index(val version: Int, val originals: List<Original>)

private data class Upload(val key: String, val digest: String)

private class Originals(private val library: SqlLibraryBackup) {
    val db = library.database
    val files = library.files
    val aliases = db.journalGamesQueries.gameAliases().executeAsList().associate { it.alias_id to it.game_id }
    fun local(slot: Slot) = if (slot.kind == MediaKind.GAME) slot.copy(owner = aliases[slot.owner] ?: slot.owner) else slot

    fun available(slot: Slot) = db.managementQueries.ownerState(slot.kind.name, slot.owner).executeAsOneOrNull() == false &&
        db.enrichmentQueries.selectedArtwork(slot.kind.name, slot.owner, slot.role.name).executeAsOneOrNull() == null

    // Exclude both active and soft-deleted screenshots, including a separate cover imported
    // from the same bytes. Older screenshot roles may predate the integrity table.
    fun privateDigests(): Set<String> {
        val hashes = db.screenshotsQueries.allAssets().executeAsList().mapTo(mutableSetOf()) { it.digest }
        for (row in db.enrichmentQueries.exportCovers().executeAsList()) {
            if (row.role != "SCREENSHOT" || row.art_source != "FILE") continue
            val key = checkNotNull(row.file_key)
            hashes += db.originalIntegrityQueries.integrityByKey(key).executeAsOneOrNull()?.digest
                ?: checkNotNull(db.readOriginal(files, key)).originalDigest()
        }
        return hashes
    }

    fun candidates(excluded: Set<String>): Map<Slot, Upload> = buildMap {
        for (row in db.enrichmentQueries.exportCovers().executeAsList()) {
            if (row.art_source != "FILE" || row.role == "SCREENSHOT") continue
            val key = row.file_key ?: continue
            val digest = db.originalIntegrityQueries.integrityByKey(key).executeAsOneOrNull()?.digest ?: continue
            if (digest in excluded || db.managementQueries.ownerState(row.media_kind, row.media_id).executeAsOneOrNull() != false) continue
            put(Slot(MediaKind.valueOf(row.media_kind), row.media_id, ArtworkRole.valueOf(row.role)), Upload(key, digest))
        }
    }
}

private const val CHUNK = 384 * 1024

internal suspend fun prepareOriginals(library: SqlLibraryBackup, versions: Versions): VaultReview {
    val actual = Originals(library)
    val remote = versions.current?.let { id ->
        Json.decodeFromString(Index.serializer(), versions.read(id)).also { require(it.version == 1) }.originals
    }.orEmpty()
    val slots = remote.associateBy { actual.local(it.slot) }
    require(slots.size == remote.size)
    for (item in remote) {
        require(objectName.matches(item.digest) && item.chunks.size in 1..(MAX_ARTWORK_BYTES + CHUNK - 1) / CHUNK)
        require(item.chunks.all { objectName.matches(it) })
    }
    val excluded = actual.privateDigests()
    val uploads = actual.candidates(excluded).filterKeys { it !in slots }
    val arrivals = slots.filter { (slot, value) -> value.digest !in excluded && actual.available(slot) }
    val titles = library.exportEntries().associate { it.ref to it.title }
    val changes = (uploads.keys + arrivals.keys).map { slot ->
        val incoming = slot in arrivals
        VaultChange(titles.getValue(slot.ref), "originalImage", if (incoming) null else slot.role.name,
            if (incoming) slot.role.name else null, incoming)
    }
    fun verifyLocal() {
        val now = Originals(library)
        val private = now.privateDigests()
        if (now.aliases != actual.aliases || now.candidates(private).filterKeys { it !in slots } != uploads ||
            arrivals.any { (slot, item) -> !now.available(slot) || item.digest in private }) throw VaultChanged()
    }

    return VaultReview(uploads.size, arrivals.size, emptyList(), changes) { choices ->
        require(choices.isEmpty())
        versions.verify()
        verifyLocal()
        val staged = mutableMapOf<Slot, String>()
        try {
            for ((slot, item) in arrivals) {
                val data = Buffer()
                for (chunk in item.chunks) {
                    val bytes = versions.readImageChunk(chunk)
                    require(bytes.size in 1..CHUNK && data.size + bytes.size <= MAX_ARTWORK_BYTES)
                    data.write(bytes)
                }
                val bytes = data.readByteArray()
                require(bytes.originalDigest() == item.digest)
                inspectArtwork(bytes)
                staged[slot] = actual.files.save(true, bytes)
            }
            if (uploads.isNotEmpty()) {
                val known = remote.associate { it.digest to it.chunks }.toMutableMap()
                val additions = uploads.map { (slot, upload) ->
                    val bytes = checkNotNull(actual.db.readOriginal(actual.files, upload.key))
                    require(bytes.originalDigest() == upload.digest)
                    val chunks = known.getOrPut(upload.digest) {
                        (bytes.indices step CHUNK).map { start ->
                            versions.writeImageChunk(bytes.copyOfRange(start, minOf(start + CHUNK, bytes.size)))
                        }
                    }
                    Original(slot, upload.digest, chunks)
                }
                versions.publish(Json.encodeToString(Index.serializer(), Index(1, remote + additions)), true) { verifyLocal() }
            } else versions.verify()
            actual.db.transaction {
                verifyLocal()
                for ((slot, key) in staged) {
                    val bytes = checkNotNull(actual.files.read(true, key))
                    require(bytes.originalDigest() == arrivals.getValue(slot).digest)
                    val image = inspectArtwork(bytes)
                    actual.db.enrichmentQueries.saveArtwork(slot.kind.name, slot.owner, slot.role.name, "FILE", null,
                        image.width.toLong(), image.height.toLong(), key, null, null)
                    actual.db.recordOriginal(key, bytes)
                }
            }
            staged.clear()
        } finally {
            staged.values.forEach { actual.files.remove(true, it) }
        }
    }
}
