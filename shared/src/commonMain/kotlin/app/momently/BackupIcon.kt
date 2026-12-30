package app.momently

import androidx.compose.foundation.Canvas
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser

internal enum class BackupGlyph(val shape: String) {
    Upload("M7 18H6A5 5 0 0 1 5 8A7 7 0 0 1 18.5 9A4.5 4.5 0 0 1 18 18H17M12 20V9M8 13L12 9L16 13"),
    CloudSync("M4 16.5A5 5 0 0 1 6 7A7 7 0 0 1 19 9A4 4 0 0 1 20 16M7 15A5 5 0 0 1 16 12L17 13M17 10V13H14M17 17A5 5 0 0 1 8 20L7 19M7 22V19H10"),
    Table("M3 4H21V20H3ZM3 9H21M3 14.5H21M9 10V20M15 10V20"),
    Complete("M21.5 12A9.5 9.5 0 1 1 2.5 12A9.5 9.5 0 1 1 21.5 12M7 12L10.5 15.5L17 9"),
}

@Composable
internal fun BackupIcon(icon: BackupGlyph, modifier: Modifier, tint: Color = LocalContentColor.current) {
    val path = remember(icon) { PathParser().parsePathString(icon.shape).toPath() }
    Canvas(modifier) {
        scale(size.minDimension / 24f, pivot = Offset.Zero) {
            drawPath(path, tint, style = Stroke(1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
