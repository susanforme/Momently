package app.momently

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import app.momently.media.MAX_ARTWORK_BYTES
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal class AndroidScreenshotPicker(private val activity: ComponentActivity) : ScreenshotPicker {
    private val resolver = activity.contentResolver
    private var pending: CompletableDeferred<List<Uri>>? = null
    private val launcher = activity.registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        pending?.complete(it)
        pending = null
    }

    init {
        activity.lifecycle.addObserver(LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_DESTROY) {
                pending?.cancel()
                pending = null
            }
        })
    }

    override suspend fun pickScreenshots(): List<ScreenshotFile>? {
        val uris = withContext(Dispatchers.Main.immediate) {
            check(pending == null && !activity.isDestroyed)
            val request = CompletableDeferred<List<Uri>>()
            pending = request
            try {
                launcher.launch(arrayOf("image/png", "image/jpeg"))
            } catch (failure: Throwable) {
                pending = null
                throw failure
            }
            try {
                request.await()
            } finally {
                // Leave the slot occupied until the OS consumes the canceled request.
                request.cancel()
            }
        }
        if (uris.isEmpty()) return null
        return withContext(Dispatchers.IO) {
            uris.distinct().mapIndexed { index, uri ->
                ensureActive()
                require(uri.scheme == "content" && !uri.authority.isNullOrBlank())
                val column = OpenableColumns.DISPLAY_NAME
                val name = resolver.query(uri, arrayOf(column), null, null, null)?.use { cursor ->
                    val position = cursor.getColumnIndex(column)
                    if (position >= 0 && cursor.moveToFirst()) cursor.getString(position) else null
                }
                ScreenshotFile(name?.substringAfterLast('/')?.substringAfterLast('\\')
                    ?.takeIf { it.isNotBlank() } ?: "Screenshot-${index + 1}") {
                    withContext(Dispatchers.IO) {
                        checkNotNull(resolver.openInputStream(uri)).use { readDocument(it, MAX_ARTWORK_BYTES) }
                    }
                }
            }
        }
    }
}

internal suspend fun shareAndroidScreenshot(activity: ComponentActivity, bytes: ByteArray) {
    val (uri, mime) = withContext(Dispatchers.IO) {
        val extension = originalExtension(bytes)
        val directory = File(activity.cacheDir, "screenshot-share")
        check(directory.mkdirs() || directory.isDirectory)
        val expires = System.currentTimeMillis() - 24L * 60 * 60 * 1000
        directory.listFiles()?.filter { it.isFile && it.lastModified() < expires }?.forEach { it.delete() }
        val copy = File.createTempFile("Momently-", ".$extension", directory)
        copy.writeBytes(bytes)
        FileProvider.getUriForFile(activity, "${activity.packageName}.screenshots", copy) to
            if (extension == "jpg") "image/jpeg" else "image/png"
    }
    withContext(Dispatchers.Main.immediate) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri("Momently", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        activity.startActivity(Intent.createChooser(intent, null))
    }
}
