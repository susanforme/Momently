package app.momently

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import app.momently.media.MAX_ARTWORK_BYTES
import app.momently.media.MAX_BACKUP_BYTES
import app.momently.media.inspectArtwork
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** One set of launchers per activity, registered before the activity starts. */
internal class AndroidBackupFiles(activity: ComponentActivity) : BackupFiles {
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

    init {
        activity.lifecycle.addObserver(LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_DESTROY) requests.close()
        })
    }

    override suspend fun save(text: String, format: ExportFormat): Boolean = withContext(Dispatchers.IO) {
        val bytes = text.encodeToByteArray()
        require(bytes.size in 1..MAX_BACKUP_BYTES)
        saveDocument(bytes, format.extension, if (format == ExportFormat.CSV) createCsv else create)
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

    override suspend fun openImage(): ByteArray? =
        read(arrayOf("image/png", "image/jpeg"), MAX_ARTWORK_BYTES) { bytes ->
            inspectArtwork(bytes)
            bytes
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
