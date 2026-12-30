package app.momently

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import app.momently.data.ArchiveInput
import app.momently.data.ArchiveReport
import app.momently.media.MAX_ARTWORK_BYTES
import app.momently.media.MAX_BACKUP_BYTES
import app.momently.media.inspectArtwork
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** One set of launchers per activity, registered before the activity starts. */
internal class AndroidBackupFiles(private val activity: ComponentActivity) :
    BackupFiles, CompleteFiles, ScreenshotPicker by AndroidScreenshotPicker(activity), ScreenshotShare {
    override suspend fun shareScreenshot(bytes: ByteArray) = shareAndroidScreenshot(activity, bytes)

    private val app = activity.applicationContext
    private val resolver = activity.contentResolver
    private val requests = DocumentRequests()

    private val create = activity.registerForActivityResult(
        ActivityResultContracts.CreateDocument(ExportFormat.JSON.mimeType),
    ) { requests.deliver(it) }
    private val createCsv = activity.registerForActivityResult(
        ActivityResultContracts.CreateDocument(ExportFormat.CSV.mimeType),
    ) { requests.deliver(it) }
    private val choose = activity.registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { requests.deliver(it) }
    private val createJpeg = activity.registerForActivityResult(
        ActivityResultContracts.CreateDocument("image/jpeg"),
    ) { requests.deliver(it) }
    private val createPng = activity.registerForActivityResult(
        ActivityResultContracts.CreateDocument("image/png"),
    ) { requests.deliver(it) }

    private val createWorkbook = activity.registerForActivityResult(
        ActivityResultContracts.CreateDocument(ExportFormat.XLSX.mimeType),
    ) { requests.deliver(it) }

    init {
        activity.lifecycle.addObserver(LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_DESTROY) requests.close()
        })
    }

    override suspend fun save(text: String, format: ExportFormat): Boolean = withContext(Dispatchers.IO) {
        require(format != ExportFormat.XLSX)
        val bytes = text.encodeToByteArray()
        require(bytes.size in 1..MAX_BACKUP_BYTES)
        saveDocument(bytes, format.extension, if (format == ExportFormat.CSV) createCsv else create)
    }

    override suspend fun saveWorkbook(bytes: ByteArray): Boolean = withContext(Dispatchers.IO) {
        require(bytes.size in 1..MAX_BACKUP_BYTES)
        saveDocument(bytes.copyOf(), ExportFormat.XLSX.extension, createWorkbook)
    }

    override suspend fun saveImage(bytes: ByteArray): Boolean = withContext(Dispatchers.IO) {
        require(bytes.size in 1..MAX_ARTWORK_BYTES)
        val snapshot = bytes.copyOf()
        val extension = originalExtension(snapshot)
        saveDocument(snapshot, extension, if (extension == "jpg") createJpeg else createPng)
    }

    private suspend fun saveDocument(
        bytes: ByteArray,
        extension: String,
        launcher: ActivityResultLauncher<String>,
    ): Boolean {
        // ACTION_CREATE_DOCUMENT creates a new document, suffixing duplicate names.
        val uri = requests.pick { launcher.launch("Momently.$extension") } ?: return false
        currentCoroutineContext().ensureActive()
        val stream = resolver.openOutputStream(uri, "wt") ?: throw IOException("Cannot open output")
        stream.use { it.write(bytes) }
        return true
    }

    override suspend fun open(): String? =
        read(arrayOf("application/json", "text/plain"), MAX_BACKUP_BYTES) {
            it.decodeToString(throwOnInvalidSequence = true)
        }

    private val createArchive = activity.registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { requests.deliver(it) }

    override suspend fun saveArchive(write: suspend ((ByteArray) -> Unit) -> ArchiveReport): ArchiveReport? {
        val uri = requests.pick { createArchive.launch("Momently.zip") } ?: return null
        return withContext(Dispatchers.IO) {
            val stream = resolver.openOutputStream(uri, "wt") ?: throw IOException("Cannot open output")
            stream.buffered().use { output -> write(output::write) }
        }
    }

    override suspend fun openArchive(): (() -> ArchiveInput)? {
        val uri = requests.pick { choose.launch(arrayOf("application/zip", "application/octet-stream")) } ?: return null
        return {
            val stream = DataInputStream(checkNotNull(resolver.openInputStream(uri)).buffered())
            object : ArchiveInput {
                override fun readFully(bytes: ByteArray) = stream.readFully(bytes)
                override fun exhausted() = stream.read() == -1
                override fun close() = stream.close()
            }
        }
    }

    override suspend fun openImage(): ByteArray? =
        read(arrayOf("image/png", "image/jpeg"), MAX_ARTWORK_BYTES) { bytes ->
            inspectArtwork(bytes)
            bytes
        }

    // Some document providers expose TTF/OTF as generic binary data. The shared
    // loader verifies the bytes before allowing replacement of the private copy.
    override suspend fun openFont(): ByteArray? =
        read(
            arrayOf(
                "font/ttf", "font/otf", "font/sfnt", "application/font-sfnt",
                "application/x-font-ttf", "application/x-font-otf", "application/vnd.ms-opentype",
                "application/octet-stream",
            ),
            MAX_FONT_BYTES,
        ) { it }

    private val fontPath get() = app.noBackupFilesDir.toPath().resolve("interface.font")

    override suspend fun readFont(): ByteArray? = withContext(Dispatchers.IO) {
        val path = fontPath
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return@withContext null
        check(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
        DataInputStream(Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)).use { input ->
            val size = Files.size(path)
            require(size in 1L..MAX_FONT_BYTES.toLong())
            ByteArray(size.toInt()).also {
                input.readFully(it)
                check(input.read() == -1)
            }
        }
    }

    override suspend fun replaceFont(bytes: ByteArray) = withContext(Dispatchers.IO) {
        require(bytes.size in 1..MAX_FONT_BYTES)
        val target = fontPath
        val temp = Files.createTempFile(target.parent, "font-", ".part")
        try {
            FileOutputStream(temp.toFile()).use {
                it.write(bytes)
                it.fd.sync()
            }
            ensureActive()
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            Unit
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    override suspend fun removeFont() = withContext(Dispatchers.IO) {
        Files.deleteIfExists(fontPath)
        Unit
    }

    private suspend fun <T> read(types: Array<String>, limit: Int, decode: (ByteArray) -> T): T? {
        val uri = requests.pick { choose.launch(types) } ?: return null
        return withContext(Dispatchers.IO) {
            val stream = resolver.openInputStream(uri) ?: throw IOException("Cannot open input")
            stream.use { decode(readDocument(it, limit)) }
        }
    }
}

/** Activity result launchers have no cancellation signal. Keep the slot until the OS replies. */
internal class DocumentRequests {
    private var pending: CompletableDeferred<Uri?>? = null
    private var closed = false

    fun deliver(uri: Uri?) {
        val result = pending ?: return
        pending = null
        result.complete(uri)
    }

    fun close() {
        closed = true
        pending?.cancel()
        pending = null
    }

    suspend fun pick(launch: () -> Unit): Uri? = withContext(Dispatchers.Main.immediate) {
        check(!closed && pending == null)
        val result = CompletableDeferred<Uri?>()
        pending = result
        try {
            launch()
        } catch (failure: Throwable) {
            pending = null
            throw failure
        }
        try {
            result.await()?.also { require(it.scheme == "content" && !it.authority.isNullOrBlank()) }
        } finally {
            // Consume a late callback without handing its URI to a subsequent import or export.
            result.cancel()
        }
    }
}

internal suspend fun readDocument(input: InputStream, limit: Int): ByteArray {
    // Content providers may stream a document with no known length.
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    val context = currentCoroutineContext()
    while (true) {
        context.ensureActive()
        val count = input.read(buffer)
        if (count == -1) break
        require(count > 0 && count <= limit - output.size())
        output.write(buffer, 0, count)
    }
    require(output.size() > 0)
    return output.toByteArray()
}
