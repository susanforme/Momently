package app.momently.data.vault

import app.momently.media.RetentionArchive
import app.momently.media.VaultChanged
import app.momently.media.VaultSettings
import app.momently.media.VaultTarget
import kotlin.uuid.Uuid
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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
    val id: String = root.encodeToByteArray().digest(),
    val saveRolling: (suspend (app.momently.media.LibraryBackup, VaultSettings, Int) -> Unit)? = null,
) {
    private val folder = root.toPath()
    val state = LocalStore(folder / "device", lock)

    fun localArchives(): List<String> {
        val fs = FileSystem.SYSTEM
        fun directory(path: Path) = fs.metadataOrNull(path)?.let { it.isDirectory && it.symlinkTarget == null } == true
        val backups = folder / "backups"
        if (!directory(folder) || !directory(backups)) return emptyList()
        return fs.list(backups).mapNotNull { entry ->
            val published = entry / "momently-v1"
            if (!archiveAlias.matches(entry.name) || !directory(entry) || !directory(published)) return@mapNotNull null
            fun regular(file: Path) = fs.metadataOrNull(file)?.takeIf {
                it.isRegularFile && it.symlinkTarget == null && (it.size ?: 0L) in 1..524288L
            }
            if (regular(published / "config") == null) return@mapNotNull null
            val head = regular(published / "head") ?: return@mapNotNull null
            entry.name to (head.lastModifiedAtMillis ?: 0L)
        }.sortedByDescending { it.second }.map { it.first }
    }

    // Reserve the alias exclusively before writing. A staging directory is not a
    // connectable Momently vault. Only a fully re-read archive is made visible.
    suspend fun createArchive(build: suspend (ArchiveDestination) -> Int): RetentionArchive {
        val fs = FileSystem.SYSTEM
        fun directory(path: Path): Boolean {
            val meta = fs.metadataOrNull(path) ?: return false
            check(meta.isDirectory && meta.symlinkTarget == null)
            return true
        }
        val backups = folder / "backups"
        if (!directory(folder)) fs.createDirectories(folder)
        if (!directory(backups)) fs.createDirectory(backups)
        check(directory(folder) && directory(backups))
        val location = "archive-" + Uuid.random()
        val reserved = backups / location
        val staging = reserved / ".building"
        val published = reserved / "momently-v1"
        fs.createDirectory(reserved, mustCreate = true)
        fs.createDirectory(staging, mustCreate = true)
        val destination = ArchiveDestination(staging)
        try {
            val count = build(destination)
            currentCoroutineContext().ensureActive()
            check(directory(folder) && directory(backups) && directory(reserved) && directory(staging))
            check(fs.metadataOrNull(published) == null)
            fs.atomicMove(staging, published)
            return RetentionArchive(location, count)
        } catch (failure: Throwable) {
            // Do not follow a replacement link or remove a concurrently created vault.
            try {
                if (directory(folder) && directory(backups) && directory(reserved) && directory(staging)) {
                    destination.discard()
                    fs.delete(staging)
                    fs.delete(reserved)
                }
            } catch (_: Exception) {
                // Any interrupted staging files contain only encrypted archive data.
            }
            throw failure
        }
    }

    fun connect(settings: VaultSettings): VaultStore {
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

private val safePath = Regex("head|sync|images|config|schedule|status|(?:objects|versions|anchors|retention)/[a-f0-9]{64}")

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

    private fun locked(action: () -> Unit) {
        if (lock != null) lock((root / ".write-lock").toString(), action) else action()
    }

    // Both device preferences participate in the same compare-and-set. Only the policy
    // may need rolling back on a failed schedule write. Neither path is a backup file.
    fun writeLocalSchedule(
        schedule: ByteArray, expected: ByteArray?, policyPath: String, policy: ByteArray, previous: ByteArray?,
    ) {
        require(policyPath.startsWith("retention/"))
        val timer = path("schedule")
        val preference = path(policyPath)
        fs.createDirectories(root)
        locked {
            if (!expected.contentEquals(readFile(timer)) || !previous.contentEquals(readFile(preference))) throw VaultChanged()
            val changed = !policy.contentEquals(previous)
            if (changed) replace(preference, policy)
            try {
                if (!schedule.contentEquals(expected)) replace(timer, schedule)
            } catch (failure: Throwable) {
                if (changed && policy.contentEquals(readFile(preference))) {
                    if (previous == null) fs.delete(preference) else replace(preference, previous)
                }
                throw failure
            }
        }
    }

    private fun replace(target: Path, bytes: ByteArray, commit: ((Path) -> Unit)? = null) {
        require(bytes.size in 1..524288)
        val dir = checkNotNull(target.parent)
        fs.createDirectories(dir)
        val temp = dir / (Uuid.random().toString() + ".partial")
        try {
            fs.write(temp, mustCreate = true) { write(bytes) }
            if (commit == null) fs.atomicMove(temp, target) else commit(temp)
        } finally {
            fs.delete(temp, mustExist = false)
        }
    }

    override suspend fun write(path: String, bytes: ByteArray, expected: ByteArray?) {
        val target = path(path)
        replace(target, bytes) { temp ->
            locked {
                if (!expected.contentEquals(readFile(target))) throw VaultChanged()
                fs.atomicMove(temp, target)
            }
        }
    }

    fun delete(key: String) = fs.delete(path(key), mustExist = false)
}
