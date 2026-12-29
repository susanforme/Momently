package app.momently

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import app.momently.media.MAX_BACKUP_BYTES
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One pair of launchers per activity, registered before the activity starts. */
internal class AndroidBackupFiles(activity: ComponentActivity) : BackupFiles {
    private val resolver = activity.contentResolver
    private var pending: CompletableDeferred<Uri?>? = null

    private val create = activity.registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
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

    override suspend fun save(json: String): Boolean {
        val bytes = withContext(Dispatchers.IO) {
            json.encodeToByteArray().also { require(it.size <= MAX_BACKUP_BYTES) }
        }
        val uri = pick { create.launch("Momently.json") } ?: return false
        withContext(Dispatchers.IO) {
            val stream = resolver.openOutputStream(uri, "wt") ?: throw IOException("Cannot open output")
            stream.use { it.write(bytes) }
        }
        return true
    }

    override suspend fun open(): String? {
        val uri = pick { choose.launch(arrayOf("application/json", "text/plain")) } ?: return null
        return withContext(Dispatchers.IO) {
            val stream = resolver.openInputStream(uri) ?: throw IOException("Cannot open input")
            stream.use {
                // Content providers may stream a document with no known length.
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val count = it.read(buffer)
                    if (count == -1) break
                    require(output.size() + count <= MAX_BACKUP_BYTES)
                    output.write(buffer, 0, count)
                }
                output.toByteArray().decodeToString(throwOnInvalidSequence = true)
            }
        }
    }
}
