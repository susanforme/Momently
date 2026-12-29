package app.momently

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

internal actual fun ImageBitmap.encodeThumbnail(): ByteArray {
    val image = Image.makeFromBitmap(asSkiaBitmap())
    try {
        val png = checkNotNull(image.encodeToData(EncodedImageFormat.PNG))
        return try { png.bytes } finally { png.close() }
    } finally {
        image.close()
    }
}
