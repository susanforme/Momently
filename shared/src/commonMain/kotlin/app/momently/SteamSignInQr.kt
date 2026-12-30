package app.momently

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.alexzhirkevich.qrose.matrix.qr.QrEncoder
import io.github.alexzhirkevich.qrose.matrix.qr.QrErrorCorrection

/** Render the challenge offline. Never send it to an image service or a disk cache. */
@Composable
internal fun SteamSignInQr(value: String) {
    val matrix = remember(value) { QrEncoder(QrErrorCorrection.M).encode(value) }
    Canvas(Modifier.size(224.dp)) {
        drawRect(Color.White)
        // Keep a four-module quiet zone and align every edge to the pixel grid.
        val step = size.minDimension.toInt() / (matrix.width + 8)
        val left = (size.width.toInt() - matrix.width * step) / 2
        val top = (size.height.toInt() - matrix.height * step) / 2
        val module = Size(step.toFloat(), step.toFloat())
        for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
            if (matrix[x, y]) {
                drawRect(Color.Black, Offset((left + x * step).toFloat(), (top + y * step).toFloat()), module)
            }
        }
    }
}
