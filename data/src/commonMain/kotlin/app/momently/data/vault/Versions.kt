package app.momently.data.vault

import app.momently.media.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.Buffer
import kotlin.io.encoding.Base64
import kotlin.time.Clock

private const val LIMIT = 64 * 1024 * 1024
private const val CHECK = "Momently vault v1"

@Serializable
private class Config(val version: Int, val encrypted: Boolean, val salt: String, val check: String)

@Serializable
private data class Block(val hash: String, val file: String, val size: Int)

@Serializable
private class Manifest(
    val parent: String?, val millis: Long, val artwork: Boolean, val uploaded: Int,
    val blocks: List<Block>, val digest: String,
) {
    fun info(id: String) = VaultVersion(id, millis, uploaded, artwork)
}

private fun encodeId(id: String) = id.also { require(objectName.matches(it)) }.encodeToByteArray()
private fun decodeId(bytes: ByteArray) = bytes.decodeToString().also { require(objectName.matches(it)) }

// Split on natural JSON section boundaries. A change in a short list should not
// shift every subsequent chunk, including the large Base64 artwork section.
private fun sections(bytes: ByteArray): Sequence<ByteArray> = sequence {
    require(bytes.size in 1..LIMIT)
    var start = 0
    var depth = 0
    var quoted = false
    var escaped = false
    for (i in bytes.indices) {
        val c = bytes[i].toInt().toChar()
        if (quoted) {
            if (escaped) escaped = false else if (c == '\\') escaped = true else if (c == '"') quoted = false
        } else when (c) {
            '"' -> quoted = true
            '[', '{' -> depth++
            ']', '}' -> depth--
        }
        val boundary = !quoted && depth == 1 && c == ',' && i - start >= 256
        if (boundary || i - start + 1 == 384 * 1024 || i == bytes.lastIndex) {
            yield(bytes.copyOfRange(start, i + 1))
            start = i + 1
        }
    }
}

internal class Versions private constructor(
    private val store: VaultStore,
    private val protection: Protection,
    private val config: ByteArray,
    private val initialized: Boolean,
    private val stream: String,
    private val pointer: ByteArray?,
    val current: String?,
) {
    val namespace = config.digest()

    companion object {
        suspend fun open(store: VaultStore, settings: VaultSettings, stream: String): Versions =
            prepare(store, settings, stream, fresh = false)

        private suspend fun prepare(
            store: VaultStore, settings: VaultSettings, stream: String, fresh: Boolean,
        ): Versions {
            require(stream == "head" || stream == "sync" || stream == "images")
            val existing = store.read("config")
            val parsed = existing?.let { Json.decodeFromString(Config.serializer(), it.decodeToString()) }
            if (parsed != null && (parsed.version != 1 || parsed.encrypted != settings.encrypted)) throw VaultLocked()
            val salt = parsed?.let { Base64.decode(it.salt) } ?: randomSalt()
            require(salt.size == 16)
            val key = if (settings.encrypted) Protection.derive(settings.password, salt) else Protection.plain
            val config = if (parsed == null) {
                val check = key.seal(CHECK.encodeToByteArray(), "config")
                Json.encodeToString(Config.serializer(), Config(1, settings.encrypted, Base64.encode(salt),
                    Base64.encode(check))).encodeToByteArray()
            } else {
                if (key.open(Base64.decode(parsed.check), "config").decodeToString() != CHECK) throw VaultLocked()
                existing
            }
            val pointer = store.read(stream)
            if (fresh) {
                check(existing == null && pointer == null)
            } else if (existing == null && (pointer != null || store.read(if (stream == "head") "sync" else "head") != null)) {
                throw VaultChanged()
            }
            val id = pointer?.let { decodeId(key.open(it, stream)) }
            return Versions(store, key, config, existing != null, stream, pointer, id)
        }
    }

    private suspend fun readObject(kind: String, id: String): ByteArray {
        require(objectName.matches(id))
        val bytes = checkNotNull(store.read("$kind/$id"))
        check(bytes.digest() == id)
        return protection.open(bytes, kind)
    }

    private suspend fun writeObject(kind: String, plain: ByteArray): String {
        val bytes = protection.seal(plain, kind)
        val id = bytes.digest()
        // Retrying a plaintext write after a lost response may find the immutable object.
        val path = "$kind/$id"
        val found = if (protection === Protection.plain) store.read(path) else null
        if (found == null) {
            try {
                store.write(path, bytes, null)
            } catch (e: VaultChanged) {
                if (!store.read(path).contentEquals(bytes)) throw e
            }
        } else check(found.contentEquals(bytes))
        return id
    }

    suspend fun readImageChunk(id: String): ByteArray {
        require(stream == "images")
        return readObject("objects", id)
    }

    suspend fun writeImageChunk(bytes: ByteArray): String {
        require(stream == "images" && bytes.size in 1..384 * 1024)
        return writeObject("objects", bytes)
    }

    private suspend fun manifest(id: String): Manifest {
        val document = readObject("versions", id).decodeToString(throwOnInvalidSequence = true)
        val value = Json.decodeFromString(Manifest.serializer(), document)
        require(value.parent == null || objectName.matches(value.parent))
        require(value.blocks.size in 1..1024 && value.blocks.sumOf { it.size.toLong() } in 1..LIMIT.toLong())
        require(value.blocks.all { it.size in 1..384 * 1024 && objectName.matches(it.file) && objectName.matches(it.hash) })
        return value
    }

    suspend fun history(limit: Int = 100): List<VaultVersion> {
        require(limit in 1..1000)
        val entries = mutableListOf<VaultVersion>()
        var id = current
        while (id != null && entries.size < limit) {
            val value = manifest(id)
            entries.add(value.info(id))
            id = value.parent
        }
        return entries
    }

    suspend fun previewRetention(keepRecent: Int, pinned: Set<String>): List<RetainedVersion> =
        audit(keepRecent, pinned) { _, _, _ -> }

    private suspend fun audit(
        keepRecent: Int, pinned: Set<String>,
        inspect: suspend (String, Manifest, ByteArray) -> Unit,
    ): List<RetainedVersion> {
        require(stream == "head")
        val pins = pinned.toSet()
        verify()
        // Fail closed on oversized histories rather than exposing a partial plan. Only one
        // snapshot is buffered at a time. This does not verify application-level restorability.
        var budget = 512L * 1024 * 1024
        var blocks = 4096
        val plan = auditRetention(current, keepRecent, pins) { id ->
            val value = manifest(id)
            check(value.millis > 0 && value.uploaded in 0..value.blocks.size && objectName.matches(value.digest))
            budget -= value.blocks.sumOf { it.size.toLong() }
            blocks -= value.blocks.size
            check(budget >= 0 && blocks >= 0)
            inspect(id, value, checkedPayload(value))
            value.info(id) to value.parent
        }
        verify()
        return plan
    }

    // The source is immutable. Its ancestors cannot be pruned in place. Re-encrypt
    // selected snapshots in a fresh namespace and build their parent links oldest first.
    suspend fun archiveTo(
        destination: ArchiveDestination, password: String, reviewed: List<RetainedVersion>,
        validate: (String, Boolean) -> Unit,
    ): Int {
        require(stream == "head" && protection !== Protection.plain && reviewed.isNotEmpty())
        val settings = VaultSettings(password = password)
        val target = prepare(destination, settings, "head", fresh = true)
        destination.write("config", target.config, null)
        val selected = reviewed.filter { it.recent || it.pinned }.mapTo(mutableSetOf()) { it.version.id }
        val pinned = reviewed.filter { it.pinned }.mapTo(mutableSetOf()) { it.version.id }
        val known = mutableMapOf<String, Block>()
        val copies = mutableListOf<Manifest>()
        val checked = audit(reviewed.count { it.recent }, pinned) { id, source, bytes ->
            validate(bytes.decodeToString(throwOnInvalidSequence = true), source.artwork)
            if (id in selected) {
                var offset = 0
                val blocks = source.blocks.map { block ->
                    val start = offset
                    offset += block.size
                    known.getOrPut(block.hash) {
                        val file = target.writeObject("objects", bytes.copyOfRange(start, offset))
                        Block(block.hash, file, block.size)
                    }
                }
                copies += Manifest(null, source.millis, source.artwork, 0, blocks, source.digest)
            }
        }
        if (checked != reviewed) throw VaultChanged()

        // Do not collapse equal snapshots that were separated by an omitted version.
        val seen = mutableSetOf<String>()
        val written = mutableListOf<VaultVersion>()
        for (copy in copies.asReversed()) {
            val uploaded = copy.blocks.count { seen.add(it.file) }
            val next = Manifest(written.lastOrNull()?.id, copy.millis, copy.artwork, uploaded, copy.blocks, copy.digest)
            val id = target.writeObject("versions", Json.encodeToString(Manifest.serializer(), next).encodeToByteArray())
            written += next.info(id)
        }
        destination.write("head", target.protection.seal(encodeId(written.last().id), "head"), null)
        val reopened = open(destination, settings, "head")
        val verified = reopened.previewRetention(1, emptySet())
        check(verified.map { it.version } == written.asReversed())
        verify()
        return written.size
    }

    suspend fun read(id: String): String =
        checkedPayload(manifest(id)).decodeToString(throwOnInvalidSequence = true)

    private suspend fun checkedPayload(value: Manifest): ByteArray {
        val buffer = Buffer()
        for (block in value.blocks) {
            val bytes = readObject("objects", block.file)
            check(bytes.size == block.size && bytes.digest() == block.hash)
            buffer.write(bytes)
        }
        val plain = buffer.readByteArray()
        check(plain.digest() == value.digest)
        return plain
    }

    // The sync pointer is the complete version identifier, including its authentication tag.
    // Do not re-read a manifest or download any blocks for an unchanged revision.
    suspend fun versionChanged(): Boolean = !pointer.contentEquals(store.read(stream))

    suspend fun verify() {
        if (versionChanged() ||
            !(if (initialized) config else null).contentEquals(store.read("config"))) throw VaultChanged()
    }

    suspend fun publish(text: String, artwork: Boolean, recheck: suspend () -> Unit = {}): VaultVersion {
        verify()
        val previous = current?.let { manifest(it) }
        val bytes = text.encodeToByteArray()
        val digest = bytes.digest()
        if (previous?.digest == digest) {
            recheck()
            verify()
            return previous.info(checkNotNull(current)).copy(changedBlocks = 0)
        }
        if (!initialized) store.write("config", config, null)
        val known = previous?.blocks.orEmpty().associateBy { it.hash }.toMutableMap()
        var uploaded = 0
        val blocks = mutableListOf<Block>()
        for (part in sections(bytes)) {
            val hash = part.digest()
            blocks += known[hash] ?: Block(hash, writeObject("objects", part), part.size).also {
                known[hash] = it
                uploaded++
            }
        }
        val version = Manifest(current, Clock.System.now().toEpochMilliseconds(), artwork, uploaded, blocks, digest)
        val id = writeObject("versions", Json.encodeToString(Manifest.serializer(), version).encodeToByteArray())
        val next = protection.seal(encodeId(id), stream)
        recheck()
        if (!config.contentEquals(store.read("config"))) throw VaultChanged()
        // Only this final conditional write makes the new revision visible to another device.
        store.write(stream, next, pointer)
        return version.info(id)
    }
}
