package app.momently

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.platform.Typeface
import okio.ByteString.Companion.toByteString
import org.jetbrains.skia.Data
import org.jetbrains.skia.FontMgr

internal actual fun decodeImportedFont(bytes: ByteArray): FontFamily {
    // Compose registers each alias only once. Family names and paths can both be reused by a replacement.
    val alias = "momently-import-" + bytes.toByteString().sha256().hex()
    val data = Data.makeFromBytes(bytes)
    val face = try {
        requireNotNull(FontMgr.default.makeFromData(data))
    } finally {
        data.close()
    }
    try {
        require(face.glyphsCount > 0 && face.unitsPerEm > 0)
        // The Compose wrapper retains the decoded face; only close it here if ownership did not transfer.
        return FontFamily(Typeface(face, alias))
    } catch (error: Throwable) {
        face.close()
        throw error
    }
}
