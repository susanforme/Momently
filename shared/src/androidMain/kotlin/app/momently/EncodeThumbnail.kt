package app.momently

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import java.io.ByteArrayOutputStream

internal actual fun ImageBitmap.encodeThumbnail(): ByteArray {
    val output = ByteArrayOutputStream()
    check(asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, output))
    return output.toByteArray()
}
