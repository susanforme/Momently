package app.momently.data

import app.momently.data.vault.Protection
import app.momently.data.vault.randomSalt
import app.momently.media.*
import kotlin.uuid.Uuid
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private const val FORMAT = "Momently.Complete.1"
private const val MAX_DOCUMENT = 64 * 1024 * 1024

@Serializable
internal data class CompleteCover(
    val kind: String, val owner: String, val role: String, val path: String, val sha256: String,
    val localOnly: Boolean = false,
) {
    fun ref() = MediaRef(MediaKind.valueOf(kind), owner)
}

@Serializable
internal data class CompleteManifest(
    val format: String,
    val recordsDigest: String,
    val screenshots: List<Screenshot>,
    val covers: List<CompleteCover>,
    val omitted: List<String>,
)

data class ArchiveReport(val originals: Int, val omissions: List<String>)

class LocalRotationException : Exception()

private val reserved = Regex("(?i)(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])")
private fun component(text: String): String {
    val value = text.map { if (it.isLetterOrDigit() || it in " .-_") it else '_' }
        .take(36).joinToString("").trim(' ', '.').ifBlank { "unknown" }
    return if (reserved.matches(value.substringBefore('.').trim())) "_$value" else value
}

private fun String.shortId() = encodeToByteArray().originalDigest().take(10)

private fun shotPath(shot: Screenshot, title: String, index: Int): String {
    val draft = shot.draft
    val date = draft.capturedAt?.replace(':', '-') ?: "undated"
    val folder = component(title) + " [" + draft.gameId.shortId() + "]"
    val platform = component(draft.platform.orEmpty())
    val extension = shot.relativePath.substringAfterLast('.')
    require(extension == "png" || extension == "jpg")
    return "screenshots/$folder/$platform/${date.take(7)}/${date}_${shot.id.take(8)}_$index.$extension"
}

private fun checkPath(path: String, folder: String) {
    require(path.startsWith("$folder/") && path.length <= 220)
    require(path.split('/').all { part ->
        part.isNotEmpty() && part.last() !in " ." && !reserved.matches(part.substringBefore('.').trim()) &&
            part.all { it.isLetterOrDigit() || it in " .-_[]" }
    })
}

private fun checksums(bytes: ByteArray, manifest: CompleteManifest) = buildString {
    appendLine("${bytes.originalDigest()}  manifest.json")
    appendLine("${manifest.recordsDigest}  records.json")
    manifest.covers.forEach { appendLine("${it.sha256}  ${it.path}") }
    manifest.screenshots.forEach { appendLine("${it.sha256}  ${it.relativePath}") }
}.encodeToByteArray()

private fun name(index: Int, path: String, encrypted: Boolean) = if (encrypted) "objects/$index" else path

/** A null password is explicit plaintext. The caller owns the output stream and atomic publication. */
suspend fun LibraryBackup.exportComplete(
    selection: Set<MediaRef>?, password: String?, emit: (ByteArray) -> Unit,
): ArchiveReport = exportComplete(selection, password, true, emit)

internal suspend fun LibraryBackup.exportComplete(
    selection: Set<MediaRef>?, password: String?, artwork: Boolean, emit: (ByteArray) -> Unit,
): ArchiveReport = withContext(Dispatchers.IO) {
    val sql = this@exportComplete as SqlLibraryBackup
    val refs = selection?.toSet()
    require(refs == null || refs.isNotEmpty())
    val salt = password?.let { randomSalt() }
    val key = if (salt == null) Protection.plain else Protection.derive(password, salt)
    val zip = ArchiveZip()
    val store = ScreenshotStore(sql.database, sql.files)
    val missing = mutableListOf<String>()
    val covers = mutableListOf<CompleteCover>()
    val keys = mutableListOf<String>()
    val shots = mutableListOf<Screenshot>()
    val records = sql.database.transactionWithResult { sql.archiveRecords(refs, artwork) }.encodeToByteArray()
    fun included(kind: String, id: String) = refs == null || MediaRef(MediaKind.valueOf(kind), id) in refs
    if (artwork) {
        val protected = sql.database.screenshotsQueries.privateDigests().executeAsList().toSet()
        val titles = sql.database.backupQueries.backupGames().executeAsList().associate { it.id to it.title }
        for (row in sql.database.backupQueries.archiveRestrictions().executeAsList()) {
            if (included(row.media_kind, row.media_id)) {
                missing += "restricted/${row.media_kind}/${row.media_id.shortId()}/${row.role}"
            }
        }
        for (row in sql.database.enrichmentQueries.exportCovers().executeAsList()) {
            if (row.art_source != "FILE" || !included(row.media_kind, row.media_id)) continue
            val original = row.file_key?.let { sql.database.readOriginal(sql.files, it) }
            if (original == null) {
                missing += "unavailable/${row.media_kind}/${row.media_id.shortId()}/${row.role}"
                continue
            }
            val ext = if (original.first() == 0xff.toByte()) "jpg" else "png"
            val path = "artwork/${row.media_kind}/${row.media_id.shortId()}_${row.role}_${covers.size}.$ext"
            checkPath(path, "artwork")
            val digest = original.originalDigest()
            covers += CompleteCover(row.media_kind, row.media_id, row.role, path, digest, digest in protected)
            keys += checkNotNull(row.file_key)
        }
        for (shot in store.list().first()) {
            ensureActive()
            if (!included("GAME", shot.draft.gameId)) continue
            if (store.read(shot.id) == null) {
                missing += "unavailable/screenshots/${shot.id}"
                continue
            }
            val path = shotPath(shot, titles.getValue(shot.draft.gameId), shots.size)
            checkPath(path, "screenshots")
            shots += shot.copy(relativePath = path)
        }
    }
    val manifest = CompleteManifest(FORMAT, records.originalDigest(), shots, covers, missing)
    sql.inspectArchive(records.decodeToString(), manifest)
    val meta = Json.encodeToString(CompleteManifest.serializer(), manifest).encodeToByteArray()
    require(meta.size <= MAX_DOCUMENT)
    zip.write("format", FORMAT.encodeToByteArray() + (salt ?: byteArrayOf()), emit)
    suspend fun write(path: String, bytes: ByteArray) {
        ensureActive()
        zip.write(path, key.seal(bytes, "$FORMAT/$path"), emit)
    }
    write("manifest.json", meta)
    write("records.json", records)
    for ((index, cover) in covers.withIndex()) {
        val bytes = checkNotNull(sql.database.readOriginal(sql.files, keys[index]))
        check(bytes.originalDigest() == cover.sha256)
        write(name(index, cover.path, salt != null), bytes)
    }
    for ((index, shot) in shots.withIndex()) {
        val bytes = checkNotNull(store.read(shot.id))
        check(bytes.originalDigest() == shot.sha256)
        write(name(index + covers.size, shot.relativePath, salt != null), bytes)
    }
    write("checksums.sha256", checksums(meta, manifest))
    emit(zip.finish())
    ArchiveReport(shots.size + covers.size, missing)
}

private class Reader(val input: ArchiveInput) {
    val zip = ArchiveZip()
    val format = zip.read(input, "format", FORMAT.length + 16)
    val encrypted = format.size == FORMAT.length + 16
    init {
        require(format.size == FORMAT.length || encrypted)
        require(format.copyOfRange(0, FORMAT.length).decodeToString() == FORMAT)
    }

    fun read(key: Protection, path: String, limit: Int = MAX_DOCUMENT): ByteArray {
        val bytes = zip.read(input, path, limit + 64)
        return key.openBlocking(bytes, "$FORMAT/$path").also { require(it.size in 1..limit) }
    }

    fun files(
        key: Protection, meta: ByteArray, manifest: CompleteManifest, job: Job,
        target: SqlLibraryBackup? = null, staged: MutableList<String>? = null,
    ) {
        val store = target?.let { ScreenshotStore(it.database, it.files) }
        val ids = mutableSetOf<String>()
        for ((index, item) in manifest.covers.withIndex()) {
            job.ensureActive()
            checkPath(item.path, "artwork")
            val role = ArtworkRole.valueOf(item.role)
            val bytes = read(key, name(index, item.path, encrypted), MAX_ARTWORK_BYTES)
            require(bytes.originalDigest() == item.sha256)
            val image = inspectArtwork(bytes)
            if (target != null) {
                val file = target.files.save(true, bytes)
                checkNotNull(staged).add(file)
                target.database.enrichmentQueries.saveArtwork(item.kind, item.owner, role.name, "FILE", null,
                    image.width.toLong(), image.height.toLong(), file, null, null)
                target.database.recordOriginal(file, bytes)
                if (item.localOnly) target.database.screenshotsQueries.protectCopies(item.sha256)
            }
        }
        for ((index, item) in manifest.screenshots.withIndex()) {
            job.ensureActive()
            checkPath(item.relativePath, "screenshots")
            require(Uuid.parse(item.id).toString() == item.id && ids.add(item.id))
            val path = name(index + manifest.covers.size, item.relativePath, encrypted)
            val bytes = read(key, path, MAX_ARTWORK_BYTES)
            require(bytes.size.toLong() == item.byteCount && bytes.originalDigest() == item.sha256)
            val image = inspectArtwork(bytes)
            require(item.width == image.width && item.height == image.height)
            store?.restore(item.draft, bytes, item.id)
        }
        require(read(key, "checksums.sha256").contentEquals(checksums(meta, manifest)))
        val end = zip.finish()
        require(end.contentEquals(ByteArray(end.size).also(input::readFully)) && input.exhausted())
        job.ensureActive()
    }
}

/** Both reads use the user's document handle. No local paths or untrusted file names enter SQLite. */
suspend fun LibraryBackup.reviewComplete(password: String?, open: () -> ArchiveInput): ImportReview =
    withContext(Dispatchers.IO) {
        val sql = this@reviewComplete as SqlLibraryBackup
        open().use { source ->
            val reader = Reader(source)
            val prefix = reader.format
            val key = if (reader.encrypted) {
                if (password == null) throw VaultLocked()
                Protection.derive(password, prefix.copyOfRange(FORMAT.length, prefix.size))
            } else {
                require(password == null)
                Protection.plain
            }
            val meta = reader.read(key, "manifest.json")
            val manifest = Json.decodeFromString(CompleteManifest.serializer(), meta.decodeToString(throwOnInvalidSequence = true))
            require(manifest.format == FORMAT)
            val data = reader.read(key, "records.json")
            require(data.originalDigest() == manifest.recordsDigest)
            val records = data.decodeToString(throwOnInvalidSequence = true)
            val summary = sql.inspectArchive(records, manifest)
            reader.files(key, meta, manifest, coroutineContext.job)
            ImportReview(summary) {
                withContext(Dispatchers.IO) {
                    val job = coroutineContext.job
                    artworkWrites.withLock {
                        open().use { reopened ->
                            val next = Reader(reopened)
                            if (!next.format.contentEquals(prefix) ||
                                !next.read(key, "manifest.json").contentEquals(meta) ||
                                next.read(key, "records.json").originalDigest() != manifest.recordsDigest
                            ) throw ImportChangedException()
                            sql.restoreArchive(records) { staged -> next.files(key, meta, manifest, job, sql, staged) }
                        }
                    }
                    summary
                }
            }
        }
    }
