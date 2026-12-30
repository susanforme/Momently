package app.momently

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

// Platform marks use the Stitch artwork palette. The adjacent platform name supplies its accessible label.
private enum class PlatformMark(val path: String) {
    Steam(
        "M12 1A11 11 0 1 1 1.8 16L5.4 17.4A3.6 3.6 0 0 0 12.3 16L16.7 13.2" +
            "A5.1 5.1 0 1 0 11.1 7.6L8.1 12.6A3.7 3.7 0 0 0 6 13.8L1 11.7A11 11 0 0 1 12 1Z" +
            "M16.1 4.4A3.7 3.7 0 1 1 16.09 4.4ZM16.1 5.7A2.4 2.4 0 1 1 16.09 5.7Z" +
            "M6.9 14A2.6 2.6 0 1 1 6.7 18L8.4 18.6Q10.4 19 10.9 17Q11.1 15.8 9.9 15.2Z",
    ),
    Switch(
        "M11 1H7Q1 1 1 7V17Q1 23 7 23H11ZM9 3H7Q3 3 3 7V17Q3 21 7 21H9Z" +
            "M6 6A1.9 1.9 0 1 1 5.99 6ZM13 1H17Q23 1 23 7V17Q23 23 17 23H13Z" +
            "M18 12A2.3 2.3 0 1 1 17.99 12Z",
    ),
    Epic(
        "M4 1H20Q22 1 22 3V18L12 23L2 18V3Q2 1 4 1Z" +
            "M4 7H7V8.5H5.4V10H6.8V11.5H5.4V13H7V14.5H4Z" +
            "M8 7H10Q11.8 7 11.8 9V10Q11.8 12 10 12H9.4V14.5H8ZM9.4 8.4V10.6H10.4V8.4Z" +
            "M12.8 7H14.2V14.5H12.8ZM19.6 10H18.2V8.5H16.9V13H18.2V11.5H19.6V13Q19.6 15 17.6 15" +
            "Q15.5 15 15.5 13V8.5Q15.5 6.7 17.6 6.7Q19.6 6.7 19.6 8.5Z",
    ),
    Xbox(
        "M6 3Q12 0 18 3Q15 3 12 5Q9 3 6 3ZM4.5 4Q-2 11 3.6 19Q4 14 10 7Q7 4 4.5 4Z" +
            "M19.5 4Q26 11 20.4 19Q20 14 14 7Q17 4 19.5 4ZM4.7 20Q12 26 19.3 20Q18 16 12 10Q6 16 4.7 20Z",
    ),
    PlayStation(
        "M9 2L15 4Q20 5.5 19 11Q18.5 14 14.5 12.5V7Q14.5 5.4 13 5.4V22L9 20.7Z" +
            "M8 12L2 14.2Q-1.5 16 3 17.4L8 19V17L5 16.3Q4 16 5.5 15.4L8 14.5Z" +
            "M14 15Q18 13.5 22 15Q25 16.4 21.4 17.7L14 20.5V18.4L19 16.6Q20 16 17.7 16L14 17Z",
    ),
    Windows("M2 4L10.5 2.8V11H2ZM12 2.6L22 1V11H12ZM2 12.5H10.5V21L2 20ZM12 12.5H22V23L12 21.4Z"),
}

@Composable
internal fun ArchivePlatformLogo(name: String, modifier: Modifier = Modifier) {
    val mark = remember(name) {
        val label = name.trim().lowercase()
        when {
            "steam" in label -> PlatformMark.Steam
            "switch" in label || label == "ns" -> PlatformMark.Switch
            "epic" in label || label == "egs" -> PlatformMark.Epic
            "xbox" in label -> PlatformMark.Xbox
            "playstation" in label || label in listOf("ps", "ps3", "ps4", "ps5") -> PlatformMark.PlayStation
            "windows" in label -> PlatformMark.Windows
            else -> null
        }
    }
    if (mark == null) {
        StitchIcon(Glyph.Game, modifier.size(24.dp))
        return
    }
    val path = remember(mark) {
        PathParser().parsePathString(mark.path).toPath().apply { fillType = PathFillType.EvenOdd }
    }
    val ink = LocalContentColor.current
    Canvas(modifier.size(24.dp)) {
        scale(size.minDimension / 24f, pivot = Offset.Zero) {
            when (mark) {
                PlatformMark.Steam -> {
                    drawCircle(Color.White, 11f, Offset(12f, 12f))
                    drawPath(path, Brush.verticalGradient(listOf(Color(0xFF111D2E), Color(0xFF132E62), Color(0xFF1387B8)), endY = 24f))
                }
                PlatformMark.Switch -> {
                    drawRoundRect(Color(0xFFE60012), Offset(2f, 2f), Size(20f, 20f), CornerRadius(4.5f))
                    scale(.68f, pivot = Offset(12f, 12f)) { drawPath(path, Color.White) }
                }
                else -> drawPath(path, ink)
            }
        }
    }
}
