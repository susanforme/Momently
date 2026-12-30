package app.momently.data.vault

import app.momently.media.VaultChanged
import app.momently.media.VaultSettings
import app.momently.media.VaultTarget
import kotlin.uuid.Uuid
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.ByteString.Companion.toByteString

internal fun ByteArray.digest() = toByteString().sha256().hex()
internal val objectName = Regex("[0-9a-f]{64}")

internal class VaultHome(
    root: String,
    val keys: ScheduleKey,
    val lock: ((String, () -> Unit) -> Unit)? = null,
    val testStore: ((VaultSettings) -> VaultStore)? = null,
) {
    private val folder = root.toPath()
    val id = root.encodeToByteArray().digest()
    val state = LocalStore(folder / "device", lock)

    fun connect(settings: VaultSettings): VaultStore {
        testStore?.let { return it(settings) }
        val location = settings.location.trim()
        return when (settings.target) {
            VaultTarget.LOCAL -> {
                val destination = when {
                    location.isEmpty() -> folder / "backups" / "default"
                    lock != null && location.toPath().isAbsolute -> location.toPath(normalize = true)
                    else -> {
                        require(location.length <= 96 && location.none { it in "/\\:*?\"<>|" || it.isISOControl() })
                        require(!location.endsWith('.'))
                        folder / "backups" / location
                    }
                }
                LocalStore(destination / "momently-v1", lock)
            }
            else -> remoteVaultStore(settings.target == VaultTarget.GITHUB, location, settings.username, settings.token)
        }
    }
}

private val safePath = Regex("head|sync|config|schedule|status|(?:objects|versions|anchors)/[a-f0-9]{64}")

internal class LocalStore(
    private val root: Path,
    private val lock: ((String, () -> Unit) -> Unit)?,
) : VaultStore {
    private val fs = FileSystem.SYSTEM

    private fun path(key: String): Path {
        require(safePath.matches(key))
        val file = root / key
        for (dir in listOfNotNull(root.parent, root, file.parent)) {
            fs.metadataOrNull(dir)?.let { check(it.isDirectory && it.symlinkTarget == null) }
        }
        return file
    }

    private fun readFile(file: Path): ByteArray? {
        val meta = fs.metadataOrNull(file) ?: return null
        check(meta.symlinkTarget == null && meta.isRegularFile)
        val size = checkNotNull(meta.size)
        check(size in 1..524288)
        return fs.read(file) { readByteArray(size).also { check(exhausted()) } }
    }

    override suspend fun read(path: String) = readFile(path(path))

    override suspend fun write(path: String, bytes: ByteArray, expected: ByteArray?) {
        require(bytes.size in 1..524288)
        val target = path(path)
        val dir = checkNotNull(target.parent)
        fs.createDirectories(dir)
        val temp = dir / (Uuid.random().toString() + ".partial")
        fun publish() {
            if (!expected.contentEquals(readFile(target))) throw VaultChanged()
            fs.atomicMove(temp, target)
        }
        try {
            fs.write(temp, mustCreate = true) { write(bytes) }
            if (lock != null) lock((root / ".write-lock").toString(), ::publish) else publish()
        } finally {
            fs.delete(temp, mustExist = false)
        }
    }

    fun delete(key: String) = fs.delete(path(key), mustExist = false)
}
