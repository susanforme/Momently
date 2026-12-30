package app.momently.data.vault

import app.momently.media.RetainedVersion
import app.momently.media.VaultChanged
import app.momently.media.VaultSettings
import app.momently.media.VaultTarget
import app.momently.media.VaultVersion
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath

// A copied backup may have the same config, and replacing a destination may change the
// config without changing its address. Bind to both. No credentials are part of the key.
internal fun retentionPath(settings: VaultSettings, namespace: String): String {
    val address = settings.location.trim()
    val location = when (settings.target) {
        VaultTarget.LOCAL -> address.ifEmpty { "default" }.toPath(normalize = true).toString()
        VaultTarget.GITHUB -> address.lowercase()
        VaultTarget.WEBDAV -> davRoot(address)
    }
    val account = if (settings.target == VaultTarget.WEBDAV) settings.username else ""
    val key = listOf(settings.target.name, location, account, namespace).joinToString("\u0000")
    return "retention/" + key.encodeToByteArray().digest()
}

@Serializable
internal class RetentionPolicy(val format: Int, val keepRecent: Int, val pins: List<String>) {
    init {
        require(format == 1 && keepRecent in 1..1000)
        require(pins.size <= 1000 && pins.all(objectName::matches) && pins.distinct().size == pins.size)
    }

    fun encode() = Json.encodeToString(serializer(), this).encodeToByteArray()

    companion object {
        fun read(bytes: ByteArray?) = if (bytes == null) RetentionPolicy(1, 5, emptyList())
        else Json.decodeFromString(serializer(), bytes.decodeToString(throwOnInvalidSequence = true))
    }
}

// Unlike the 100-row history page, this must reach the root. Each immutable manifest
// references its parent. Pruning any ancestor would break history traversal.
internal suspend fun auditRetention(
    head: String?, keepRecent: Int, pinned: Set<String>,
    inspect: suspend (String) -> Pair<VaultVersion, String?>,
): List<RetainedVersion> {
    require(keepRecent > 0)
    val pins = pinned.toSet()
    require(pins.all(objectName::matches))
    val seen = mutableSetOf<String>()
    val result = mutableListOf<RetainedVersion>()
    var next = head
    while (next != null) {
        val id = next
        check(objectName.matches(id) && seen.add(id) && seen.size <= 1000)
        val (version, parent) = inspect(id)
        check(version.id == id)
        result += RetainedVersion(version, result.size < keepRecent, id in pins, result.isNotEmpty())
        next = parent
    }
    require(seen.containsAll(pins))
    return result.toList()
}

internal val archiveAlias = Regex("archive-[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}")

internal fun VaultSettings.historyLimit() =
    if (target == VaultTarget.LOCAL && archiveAlias.matches(location.trim())) 1000 else 100

private val backupPath = Regex("head|config|(?:objects|versions)/[a-f0-9]{64}")

/** This capability is shared by preview and execution. It cannot access sync or image streams. */
internal class RetentionSource(private val delegate: VaultStore) : VaultStore {
    override suspend fun read(path: String): ByteArray? {
        require(backupPath.matches(path))
        val bytes = delegate.read(path)
        if (path == "config" && bytes == null) throw VaultChanged()
        return bytes
    }

    override suspend fun write(path: String, bytes: ByteArray, expected: ByteArray?) =
        error("Retention cannot write to the source")
}

/** Only create new files. On failure leave foreign or modified entries untouched. */
internal class ArchiveDestination(private val root: Path) : VaultStore {
    private val local = LocalStore(root, null)
    private val created = mutableMapOf<String, String>()

    override suspend fun read(path: String): ByteArray? {
        require(backupPath.matches(path))
        return local.read(path)
    }

    override suspend fun write(path: String, bytes: ByteArray, expected: ByteArray?) {
        require(backupPath.matches(path) && expected == null)
        local.write(path, bytes, null)
        created[path] = bytes.digest()
    }

    suspend fun discard() {
        for ((path, digest) in created) {
            if (local.read(path)?.digest() == digest) local.delete(path)
        }
        for (dir in listOf("objects", "versions")) FileSystem.SYSTEM.delete(root / dir, mustExist = false)
    }
}
