package app.momently

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import app.momently.media.MAX_ARTWORK_BYTES
import app.momently.media.MAX_BACKUP_BYTES
import app.momently.media.inspectArtwork
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One set of launchers per activity, registered before the activity starts. */
internal class AndroidBackupFiles(activity: ComponentActivity) : BackupFiles {
    private val resolver = activity.contentResolver
    private var pending: CompletableDeferred<Uri?>? = null

    private val create = activity.registerForActivityResult(
        ActivityResultContracts.CreateDocument(ExportFormat.JSON.mimeType),
    ) { pending?.complete(it) }
    private val createCsv = activity.registerForActivityResult(
        ActivityResultContracts.CreateDocument(ExportFormat.CSV.mimeType),
    ) { pending?.complete(it) }
    private val choose = activity.registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { pending?.complete(it) }

    private suspend fun pick(launch: () -> Unit): Uri? = withContext(Dispatchers.Main.immediate) {
        check(pending == null)
        val result = CompletableDeferred<Uri?>()
        pending = result
        try {
            launch()
            result.await()?.also { require(it.scheme == "content") }
        } finally {
            pending = null
        }
    }

    override suspend fun save(text: String, format: ExportFormat): Boolean {
        val bytes = withContext(Dispatchers.IO) {
            text.encodeToByteArray().also { require(it.size in 1..MAX_BACKUP_BYTES) }
        }
        val launcher = if (format == ExportFormat.CSV) createCsv else create
        val uri = pick { launcher.launch("Momently.${format.extension}") } ?: return false
        withContext(Dispatchers.IO) {
            val stream = resolver.openOutputStream(uri, "wt") ?: throw IOException("Cannot open output")
            stream.use { it.write(bytes) }
        }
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
        val uri = pick { choose.launch(types) } ?: return null
        return withContext(Dispatchers.IO) {
            val stream = resolver.openInputStream(uri) ?: throw IOException("Cannot open input")
            stream.use {
                // Content providers may stream a document with no known length.
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val count = it.read(buffer)
                    if (count == -1) break
                    require(count > 0 && output.size() + count <= limit)
                    output.write(buffer, 0, count)
                }
                require(output.size() > 0)
                decode(output.toByteArray())
            }
        }
    }
}
