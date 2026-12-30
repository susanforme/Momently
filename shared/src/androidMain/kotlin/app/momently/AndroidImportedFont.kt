package app.momently

import android.annotation.TargetApi
import android.graphics.Typeface
import android.os.Build
import androidx.compose.ui.text.font.FontFamily
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer

internal actual fun decodeImportedFont(bytes: ByteArray): FontFamily {
    val face = if (Build.VERSION.SDK_INT >= 29) loadMemoryFont(bytes) else loadDescriptorFont(bytes)
    return FontFamily(face)
}

@TargetApi(29)
private fun loadMemoryFont(bytes: ByteArray): Typeface {
    val buffer = ByteBuffer.allocateDirect(bytes.size)
    buffer.put(bytes)
    buffer.flip()
    val font = android.graphics.fonts.Font.Builder(buffer).build()
    val family = android.graphics.fonts.FontFamily.Builder(font).build()
    return Typeface.CustomFallbackBuilder(family).setStyle(font.style).build()
}

private fun loadDescriptorFont(bytes: ByteArray): Typeface {
    // API 26–28 supports file descriptors, not Font.Builder(ByteBuffer). Android sets java.io.tmpdir
    // to the app cache. Unlink the empty file before writing, so only its private descriptor sees data.
    val temp = File.createTempFile("momently-font-", ".tmp")
    try {
        return RandomAccessFile(temp, "rw").use { file ->
            check(temp.delete())
            file.write(bytes)
            file.seek(0)
            requireNotNull(Typeface.Builder(file.fd).build())
        }
    } finally {
        temp.delete()
    }
}
