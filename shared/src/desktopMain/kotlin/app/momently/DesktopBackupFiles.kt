package app.momently

import app.momently.data.rollingBackups
import app.momently.data.providers.readHeroicEpic
import app.momently.resources.*
import app.momently.data.ArchiveInput
import app.momently.data.ArchiveReport
import app.momently.media.MAX_ARTWORK_BYTES
import app.momently.media.MAX_BACKUP_BYTES
import java.awt.EventQueue
import java.awt.FileDialog
import java.awt.Frame
import java.io.DataInputStream
import java.io.FileOutputStream
import java.nio.channels.Channels
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

class DesktopBackupFiles(private val owner: Frame) :
    BackupFiles, CompleteFiles, LocalBackupFiles, StoreFolderPicker, ClientReader, ScreenshotPicker by DesktopScreenshotPicker(owner) {
    private val icons = androidx.compose.runtime.mutableStateOf(app.momently.data.DesktopSteamIconFiles())
    override val steamIcons get() = icons.value

    override suspend fun readClient(platform: app.momently.data.PlatformSource, choose: Boolean, language: String): app.momently.data.ClientScan? {
        val folder = if (choose) chooseStoreDirectory(owner, null)?.toFile() ?: return null else null
        val result = app.momently.data.scanDesktopProgress(platform, folder, language)
        if (platform == app.momently.data.PlatformSource.STEAM && result.snapshots.isNotEmpty()) {
            icons.value = app.momently.data.DesktopSteamIconFiles(folder)
        }
        return result
    }

    override val epicImport = LocalStoreImport(
        Res.string.store_heroic_title, Res.string.store_heroic_help, Res.string.store_heroic_failure,
    ) { account -> chooseHeroicDirectory(owner)?.let { readHeroicEpic(it, account) } }

    override suspend fun pickFolder(store: app.momently.media.GameStore, read: suspend (String) -> app.momently.media.StoreBatch) =
        selectStoreFolder(owner, store, read)

    private suspend fun select(
        mode: Int,
        extension: String = ExportFormat.JSON.extension,
        fontsOnly: Boolean = false,
    ): Path? = suspendCancellableCoroutine { continuation ->
        // Enter the modal AWT loop after Compose has released the current input dispatch.
        EventQueue.invokeLater {
            if (!continuation.isActive) return@invokeLater
            continuation.resumeWith(runCatching {
                if (!owner.isShowing) return@runCatching null
                val dialog = FileDialog(owner, "Momently", mode)
                try {
                    continuation.invokeOnCancellation {
                        // A visible dialog runs a nested event loop; never dispose it off the EDT.
                        EventQueue.invokeLater { if (dialog.isDisplayable) dialog.dispose() }
                    }
                    if (!continuation.isActive) return@runCatching null
                    if (mode == FileDialog.SAVE) {
                        val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
                        dialog.file = "Momently-$stamp.$extension"
                    }
                    if (fontsOnly) {
                        dialog.setFilenameFilter { _, name -> isFontName(name) }
                    }
                    dialog.isVisible = true
                    dialog.files.singleOrNull()?.toPath()
                } finally {
                    dialog.dispose()
                }
            })
        }
    }

    override suspend fun openFont(): ByteArray? {
        val path = select(FileDialog.LOAD, fontsOnly = true) ?: return null
        return withContext(Dispatchers.IO) {
            // The Windows native dialog may ignore the AWT filename filter.
            require(isFontName(path.fileName.toString()))
            readFontBytes(path)
        }
    }

    override suspend fun readFont(): ByteArray? = withContext(Dispatchers.IO) {
        DesktopFontFile(fontFolder()).read()
    }

    override suspend fun replaceFont(bytes: ByteArray) = withContext(Dispatchers.IO) {
        DesktopFontFile(fontFolder()).replace(bytes) { ensureActive() }
    }

    override suspend fun removeFont() = withContext(Dispatchers.IO) {
        DesktopFontFile(fontFolder()).remove()
    }

    override suspend fun saveImage(bytes: ByteArray): Boolean =
        saveDesktopOriginal(bytes) { extension -> select(FileDialog.SAVE, extension) }

    override suspend fun saveLocal(
        backup: app.momently.media.LibraryBackup,
        write: suspend ((ByteArray) -> Unit) -> ArchiveReport,
    ) = withContext(Dispatchers.IO) { rollingBackups(backup).save(write = write) }

    override suspend fun saveArchive(write: suspend ((ByteArray) -> Unit) -> ArchiveReport): ArchiveReport? {
        val path = select(FileDialog.SAVE, "zip") ?: return null
        return withContext(Dispatchers.IO) {
            val temp = Files.createTempFile(path.toAbsolutePath().parent, ".momently-", ".part")
            try {
                val report = Files.newOutputStream(temp).buffered().use { output -> write(output::write) }
                ensureActive()
                Files.move(temp, path)
                report
            } finally {
                Files.deleteIfExists(temp)
            }
        }
    }

    override suspend fun openArchive(): (() -> ArchiveInput)? {
        val path = select(FileDialog.LOAD) ?: return null
        return {
            val stream = DataInputStream(Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).buffered())
            object : ArchiveInput {
                override fun readFully(bytes: ByteArray) = stream.readFully(bytes)
                override fun exhausted() = stream.read() == -1
                override fun close() = stream.close()
            }
        }
    }

    override suspend fun openImage(): ByteArray? {
        val path = select(FileDialog.LOAD) ?: return null
        return withContext(Dispatchers.IO) { readDocument(path, MAX_ARTWORK_BYTES) }
    }

    override suspend fun open(): String? {
        val path = select(FileDialog.LOAD) ?: return null
        return withContext(Dispatchers.IO) { readBackup(path) }
    }

    override suspend fun saveWorkbook(bytes: ByteArray): Boolean =
        saveDesktopWorkbook(bytes) { extension -> select(FileDialog.SAVE, extension) }

    override suspend fun save(text: String, format: ExportFormat): Boolean {
        require(format != ExportFormat.XLSX)
        val path = select(FileDialog.SAVE, format.extension) ?: return false
        withContext(Dispatchers.IO) { writeBackup(path, text) { ensureActive() } }
        return true
    }
}

internal suspend fun saveDesktopWorkbook(
    bytes: ByteArray,
    choose: suspend (String) -> Path?,
): Boolean = withContext(Dispatchers.IO) {
    require(bytes.size in 1..MAX_BACKUP_BYTES)
    val snapshot = bytes.copyOf()
    val path = choose(ExportFormat.XLSX.extension) ?: return@withContext false
    ensureActive()
    writeDocument(path, snapshot, MAX_BACKUP_BYTES) { ensureActive() }
    true
}

internal suspend fun saveDesktopOriginal(
    bytes: ByteArray,
    choose: suspend (String) -> Path?,
): Boolean = withContext(Dispatchers.IO) {
    require(bytes.size in 1..MAX_ARTWORK_BYTES)
    val snapshot = bytes.copyOf()
    val path = choose(originalExtension(snapshot)) ?: return@withContext false
    ensureActive()
    writeDocument(path, snapshot, MAX_ARTWORK_BYTES) { ensureActive() }
    true
}

internal fun readBackup(path: Path): String =
    readDocument(path, MAX_BACKUP_BYTES).decodeToString(throwOnInvalidSequence = true)

private fun readDocument(path: Path, maxBytes: Int): ByteArray {
    require(Files.isRegularFile(path) && Files.size(path) in 1L..maxBytes.toLong())
    val bytes = Files.newInputStream(path).use { it.readNBytes(maxBytes + 1) }
    require(bytes.size in 1..maxBytes)
    return bytes
}

internal fun writeBackup(path: Path, json: String, checkActive: () -> Unit = {}) {
    writeDocument(path, json.encodeToByteArray(throwOnInvalidSequence = true), MAX_BACKUP_BYTES, checkActive)
}

private fun writeDocument(path: Path, bytes: ByteArray, limit: Int, checkActive: () -> Unit) {
    require(bytes.size in 1..limit)
    val temp = Files.createTempFile(path.toAbsolutePath().parent, ".momently-", ".part")
    try {
        Files.write(temp, bytes)
        check(readDocument(temp, limit).contentEquals(bytes))
        checkActive()
        // Never replace an existing file, even on a name collision.
        Files.move(temp, path)
    } finally {
        Files.deleteIfExists(temp)
    }
}

private fun isFontName(name: String): Boolean =
    name.endsWith(".ttf", ignoreCase = true) || name.endsWith(".otf", ignoreCase = true)

private fun fontFolder(): Path {
    val home = Path.of(System.getProperty("user.home"))
    val os = System.getProperty("os.name")
    fun envPath(name: String) = System.getenv(name)?.takeIf { it.isNotBlank() }
        ?.let { Path.of(it) }?.takeIf { it.isAbsolute }
    val app = when {
        os.startsWith("Mac") -> home.resolve("Library/Application Support/Momently")
        os.startsWith("Windows") ->
            (envPath("LOCALAPPDATA") ?: home.resolve("AppData/Local")).resolve("Momently")
        else -> (envPath("XDG_DATA_HOME") ?: home.resolve(".local/share")).resolve("momently")
    }
    return app.resolve("appearance")
}

private fun readFontBytes(path: Path): ByteArray {
    require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
    return Files.newByteChannel(path, LinkOption.NOFOLLOW_LINKS).use { channel ->
        val size = channel.size()
        require(size in 1L..MAX_FONT_BYTES.toLong())
        val input = DataInputStream(Channels.newInputStream(channel))
        ByteArray(size.toInt()).also {
            input.readFully(it)
            check(input.read() == -1)
        }
    }
}

/** Only the validated bytes are persisted, separate from the database and original media. */
internal class DesktopFontFile(private val folder: Path) {
    private val target = folder.resolve("interface.font")

    private fun checkFolder() {
        check(!Files.isSymbolicLink(folder.parent) && !Files.isSymbolicLink(folder))
    }

    fun read(): ByteArray? {
        checkFolder()
        if (Files.notExists(target, LinkOption.NOFOLLOW_LINKS)) return null
        return readFontBytes(target)
    }

    fun replace(bytes: ByteArray, checkActive: () -> Unit = {}) {
        require(bytes.size in 1..MAX_FONT_BYTES)
        checkFolder()
        if ("posix" in folder.fileSystem.supportedFileAttributeViews()) {
            val permissions = PosixFilePermissions.fromString("rwx------")
            Files.createDirectories(folder, PosixFilePermissions.asFileAttribute(permissions))
        } else {
            Files.createDirectories(folder)
        }
        val temp = Files.createTempFile(folder, ".font-", ".part")
        try {
            FileOutputStream(temp.toFile()).use {
                it.write(bytes)
                it.fd.sync()
            }
            checkActive()
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    fun remove() {
        checkFolder()
        Files.deleteIfExists(target)
    }
}
