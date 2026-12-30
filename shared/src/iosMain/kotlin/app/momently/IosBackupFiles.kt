@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package app.momently

import app.momently.media.MAX_ARTWORK_BYTES
import app.momently.media.MAX_BACKUP_BYTES
import app.momently.media.inspectArtwork
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import platform.Foundation.*
import platform.UIKit.UIAccessibilityIsReduceMotionEnabled
import platform.UIKit.UIAdaptivePresentationControllerDelegateProtocol
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UIKit.UIPresentationController
import platform.UIKit.UIViewController
import platform.UIKit.presentationController
import platform.UniformTypeIdentifiers.UTTypeFont
import platform.UniformTypeIdentifiers.UTTypeJPEG
import platform.UniformTypeIdentifiers.UTTypeJSON
import platform.UniformTypeIdentifiers.UTTypeCommaSeparatedText
import platform.UniformTypeIdentifiers.UTTypePNG
import platform.darwin.NSObject
import platform.posix.ENOENT
import platform.posix.SEEK_END
import platform.posix.SEEK_SET
import platform.posix.errno
import platform.posix.fclose
import platform.posix.fflush
import platform.posix.fileno
import platform.posix.fsync
import platform.posix.fopen
import platform.posix.fread
import platform.posix.fseek
import platform.posix.ftell
import platform.posix.fwrite
import platform.posix.remove
import platform.posix.rename
import platform.posix.unlink

internal class IosBackupFiles(private val presenter: UIViewController) : BackupFiles, ScreenshotPicker {
    // UIKit stores its document picker delegate weakly.
    private var activeDelegate: PickerDelegate? = null

    private suspend fun pick(create: () -> UIDocumentPickerViewController): NSURL? =
        pickMany(create)?.single()

    private suspend fun pickMany(create: () -> UIDocumentPickerViewController): List<NSURL>? =
        withContext(Dispatchers.Main.immediate) {
            check(activeDelegate == null && presenter.presentedViewController == null && presenter.view.window != null)
            val picker = create()
            val delegate = PickerDelegate()
            activeDelegate = delegate
            picker.delegate = delegate
            try {
                presenter.presentViewController(
                    picker, animated = !UIAccessibilityIsReduceMotionEnabled(), completion = null,
                )
                picker.presentationController?.delegate = delegate
                delegate.result.await()
            } finally {
                picker.presentationController?.delegate = null
                picker.delegate = null
                activeDelegate = null
                if (!delegate.result.isCompleted) {
                    picker.dismissViewControllerAnimated(false, completion = null)
                }
            }
        }

    override suspend fun save(text: String, format: ExportFormat): Boolean = withContext(Dispatchers.IO) {
        require(format != ExportFormat.XLSX)
        // UIKit infers the exported document type from the source URL's extension.
        val type = if (format == ExportFormat.CSV) UTTypeCommaSeparatedText else UTTypeJSON
        val bytes = text.encodeToByteArray()
        require(bytes.size in 1..MAX_BACKUP_BYTES)
        saveDocument(bytes, type.preferredFilenameExtension ?: format.extension)
    }

    override suspend fun saveWorkbook(bytes: ByteArray): Boolean = withContext(Dispatchers.IO) {
        require(bytes.size in 1..MAX_BACKUP_BYTES)
        saveDocument(bytes.copyOf(), ExportFormat.XLSX.extension)
    }

    override suspend fun saveImage(bytes: ByteArray): Boolean = withContext(Dispatchers.IO) {
        require(bytes.size in 1..MAX_ARTWORK_BYTES)
        val snapshot = bytes.copyOf()
        saveDocument(snapshot, originalExtension(snapshot))
    }

    private suspend fun saveDocument(bytes: ByteArray, suffix: String): Boolean {
        val path = NSTemporaryDirectory().trimEnd('/') + "/Momently-${NSUUID().UUIDString}.$suffix"
        try {
            writeBytes(path, bytes)
            return pick {
                UIDocumentPickerViewController(
                    forExportingURLs = listOf(NSURL.fileURLWithPath(path)),
                    asCopy = true,
                )
            } != null
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { remove(path) }
        }
    }

    override suspend fun open(): String? =
        read(MAX_BACKUP_BYTES, { it.decodeToString(throwOnInvalidSequence = true) }) {
            UIDocumentPickerViewController(forOpeningContentTypes = listOf(UTTypeJSON), asCopy = true)
        }

    override suspend fun pickScreenshots(): List<ScreenshotFile>? {
        val urls = pickMany {
            UIDocumentPickerViewController(forOpeningContentTypes = listOf(UTTypePNG, UTTypeJPEG), asCopy = false)
                .apply { allowsMultipleSelection = true }
        } ?: return null
        return urls.map { url ->
            require(url.isFileURL())
            ScreenshotFile(checkNotNull(url.lastPathComponent)) {
                withContext(Dispatchers.IO) {
                    val scoped = url.startAccessingSecurityScopedResource()
                    try {
                        checkNotNull(readBytes(checkNotNull(url.path), MAX_ARTWORK_BYTES))
                    } finally {
                        if (scoped) url.stopAccessingSecurityScopedResource()
                    }
                }
            }
        }
    }

    override suspend fun openImage(): ByteArray? =
        read(MAX_ARTWORK_BYTES, { bytes -> inspectArtwork(bytes); bytes }) {
            UIDocumentPickerViewController(forOpeningContentTypes = listOf(UTTypePNG, UTTypeJPEG), asCopy = true)
        }

    override suspend fun openFont(): ByteArray? =
        read(MAX_FONT_BYTES, { it }) {
            UIDocumentPickerViewController(forOpeningContentTypes = listOf(UTTypeFont), asCopy = true)
        }

    private val fontFolder get() = NSHomeDirectory() + "/Library/Application Support/Momently/appearance"
    private val fontPath get() = "$fontFolder/interface.font"

    override suspend fun readFont(): ByteArray? = withContext(Dispatchers.IO) {
        readBytes(fontPath, MAX_FONT_BYTES)
    }

    override suspend fun replaceFont(bytes: ByteArray) = withContext(Dispatchers.IO) {
        require(bytes.size in 1..MAX_FONT_BYTES)
        val folder = fontFolder
        check(NSFileManager.defaultManager.createDirectoryAtPath(folder, true, null, null))
        check(NSURL.fileURLWithPath(folder).setResourceValue(
            NSNumber(bool = true), NSURLIsExcludedFromBackupKey, null,
        ))
        val temp = "$folder/${NSUUID().UUIDString}.part"
        try {
            writeBytes(temp, bytes)
            currentCoroutineContext().ensureActive()
            check(rename(temp, fontPath) == 0)
        } finally {
            unlink(temp)
        }
    }

    override suspend fun removeFont() = withContext(Dispatchers.IO) {
        check(unlink(fontPath) == 0 || errno == ENOENT)
    }

    private fun writeBytes(path: String, bytes: ByteArray) {
        val file = checkNotNull(fopen(path, "wb"))
        try {
            bytes.usePinned {
                check(fwrite(it.addressOf(0), 1uL, bytes.size.toULong(), file) == bytes.size.toULong())
            }
            check(fflush(file) == 0 && fsync(fileno(file)) == 0)
        } finally {
            check(fclose(file) == 0)
        }
    }

    private fun readBytes(path: String, limit: Int): ByteArray? {
        val file = fopen(path, "rb") ?: run {
            check(errno == ENOENT)
            return null
        }
        try {
            check(fseek(file, 0L, SEEK_END) == 0)
            val size = ftell(file)
            require(size in 1L..limit.toLong())
            check(fseek(file, 0L, SEEK_SET) == 0)
            val bytes = ByteArray(size.toInt())
            bytes.usePinned {
                check(fread(it.addressOf(0), 1uL, size.toULong(), file) == size.toULong())
            }
            return bytes
        } finally {
            fclose(file)
        }
    }

    private suspend fun <T> read(
        limit: Int,
        decode: (ByteArray) -> T,
        create: () -> UIDocumentPickerViewController,
    ): T? {
        // Import a sandbox copy. Never read or remove the user's original in place.
        val copy = pick(create) ?: return null
        require(copy.isFileURL())
        val path = checkNotNull(copy.path)
        try {
            return withContext(Dispatchers.IO) {
                decode(checkNotNull(readBytes(path, limit)))
            }
        } finally {
            // Only clean up known app-owned import locations.
            val local = path.removePrefix("/private")
            val temp = NSTemporaryDirectory().removePrefix("/private").trimEnd('/') + "/"
            val inbox = NSHomeDirectory().removePrefix("/private") + "/Documents/Inbox/"
            if (local.startsWith(temp) || local.startsWith(inbox)) {
                withContext(NonCancellable + Dispatchers.IO) { remove(path) }
            }
        }
    }
}

private class PickerDelegate : NSObject(), UIDocumentPickerDelegateProtocol, UIAdaptivePresentationControllerDelegateProtocol {
    val result = CompletableDeferred<List<NSURL>?>()

    override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
        val urls = didPickDocumentsAtURLs.filterIsInstance<NSURL>()
        if (urls.isNotEmpty() && urls.size == didPickDocumentsAtURLs.size) result.complete(urls)
        else result.completeExceptionally(IllegalStateException("Invalid document selection"))
    }

    // An interactive sheet dismissal need not produce a document selection callback.
    override fun presentationControllerDidDismiss(presentationController: UIPresentationController) {
        result.complete(null)
    }

    override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) {
        result.complete(null)
    }
}
