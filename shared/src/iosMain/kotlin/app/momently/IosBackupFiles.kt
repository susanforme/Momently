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
import kotlinx.coroutines.withContext
import platform.Foundation.NSHomeDirectory
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUUID
import platform.UIKit.UIAccessibilityIsReduceMotionEnabled
import platform.UIKit.UIAdaptivePresentationControllerDelegateProtocol
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UIKit.UIPresentationController
import platform.UIKit.UIViewController
import platform.UIKit.presentationController
import platform.UniformTypeIdentifiers.UTTypeJPEG
import platform.UniformTypeIdentifiers.UTTypeJSON
import platform.UniformTypeIdentifiers.UTTypeCommaSeparatedText
import platform.UniformTypeIdentifiers.UTTypePNG
import platform.darwin.NSObject
import platform.posix.SEEK_END
import platform.posix.SEEK_SET
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fread
import platform.posix.fseek
import platform.posix.ftell
import platform.posix.fwrite
import platform.posix.remove

internal class IosBackupFiles(private val presenter: UIViewController) : BackupFiles {
    // UIKit stores its document picker delegate weakly.
    private var activeDelegate: PickerDelegate? = null

    private suspend fun pick(create: () -> UIDocumentPickerViewController): NSURL? =
        withContext(Dispatchers.Main.immediate) {
            check(activeDelegate == null && presenter.presentedViewController == null && presenter.view?.window != null)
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
        // UIKit infers the exported document type from the source URL's extension.
        val type = if (format == ExportFormat.CSV) UTTypeCommaSeparatedText else UTTypeJSON
        val bytes = text.encodeToByteArray()
        require(bytes.size in 1..MAX_BACKUP_BYTES)
        saveDocument(bytes, type.preferredFilenameExtension ?: format.extension)
    }

    override suspend fun saveImage(bytes: ByteArray): Boolean = withContext(Dispatchers.IO) {
        require(bytes.size in 1..MAX_ARTWORK_BYTES)
        val snapshot = bytes.copyOf()
        saveDocument(snapshot, originalExtension(snapshot))
    }

    private suspend fun saveDocument(bytes: ByteArray, suffix: String): Boolean {
        val path = NSTemporaryDirectory().trimEnd('/') + "/Momently-${NSUUID().UUIDString}.$suffix"
        try {
            val file = checkNotNull(fopen(path, "wb"))
            try {
                bytes.usePinned {
                    check(fwrite(it.addressOf(0), 1uL, bytes.size.toULong(), file) == bytes.size.toULong())
                }
            } finally {
                check(fclose(file) == 0)
            }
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

    override suspend fun openImage(): ByteArray? =
        read(MAX_ARTWORK_BYTES, { bytes -> inspectArtwork(bytes); bytes }) {
            UIDocumentPickerViewController(forOpeningContentTypes = listOf(UTTypePNG, UTTypeJPEG), asCopy = true)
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
                val file = checkNotNull(fopen(path, "rb"))
                try {
                    check(fseek(file, 0L, SEEK_END) == 0)
                    val size = ftell(file)
                    require(size in 1L..limit.toLong())
                    check(fseek(file, 0L, SEEK_SET) == 0)
                    val bytes = ByteArray(size.toInt())
                    bytes.usePinned {
                        check(fread(it.addressOf(0), 1uL, size.toULong(), file) == size.toULong())
                    }
                    decode(bytes)
                } finally {
                    fclose(file)
                }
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
    val result = CompletableDeferred<NSURL?>()

    override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
        val url = didPickDocumentsAtURLs.singleOrNull() as? NSURL
        if (url != null) result.complete(url)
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
