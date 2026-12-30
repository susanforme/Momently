package app.momently

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/** Outlined glyphs on a shared 24-unit grid. Parent controls provide accessible names. */
internal enum class Glyph(val outline: String) {
    Movie("M3 10H21V19Q21 21 19 21H5Q3 21 3 19ZM3 10L2 6L20 2L21 6L3 10M7 5L10 8M13 4L16 7"),
    Game("M8 5H16Q20 5 21 11L22 17Q22 22 18 19L15 16H9L6 19Q2 22 2 17L3 11Q4 5 8 5ZM6 11H10M8 9V13M15 12H15.3M18 10H18.3"),
    Series("M4 4H20Q22 4 22 6V16Q22 18 20 18H4Q2 18 2 16V6Q2 4 4 4ZM8 21H16M10 8L15 11L10 14Z"),
    Music("M9 17V6L21 3V15M9 10L21 7M9 17C9 21 2 22 2 18C2 15 9 14 9 17ZM21 15C21 19 14 20 14 16C14 13 21 12 21 15Z"),
    Search("M18 10.5A7.5 7.5 0 1 1 3 10.5A7.5 7.5 0 1 1 18 10.5ZM16 16L21 21"),
    Settings("M3 6H6M10 6H21M3 12H14M18 12H21M3 18H7M11 18H21M10 6A2 2 0 1 1 6 6A2 2 0 1 1 10 6M18 12A2 2 0 1 1 14 12A2 2 0 1 1 18 12M11 18A2 2 0 1 1 7 18A2 2 0 1 1 11 18"),
    Backup("M4 9H20V20H4ZM3 4H21V9H3ZM9 13H15"),
    Server("M5 3H19Q21 3 21 5V8Q21 10 19 10H5Q3 10 3 8V5Q3 3 5 3ZM5 14H19Q21 14 21 16V19Q21 21 19 21H5Q3 21 3 19V16Q3 14 5 14ZM7 6.5H7.5M7 17.5H7.5"),
    Minimize("M4 12H20"),
    Maximize("M5 5H19V19H5Z"),
    Restore("M4 8H16V20H4ZM8 8V4H20V16H16"),
    Plus("M5 12H19M12 5V19"),
    Crown("M3 6L8 11L12 4L16 11L21 6L19 17H5ZM6 20H18"),
    Stats("M5 20V11H8V20ZM11 20V4H14V20ZM17 20V8H20V20Z"),
    Grid("M4 4H10V10H4ZM14 4H20V10H14ZM4 14H10V20H4ZM14 14H20V20H14Z"),
    List("M4 6H5M9 6H21M4 12H5M9 12H21M4 18H5M9 18H21"),
    Back("M20 12H4M11 5L4 12L11 19"),
    More("M4 12H5M11.5 12H12.5M19 12H20"),
    Star("M12 2.5L15 8.7L22 9.6L17 14.4L18.2 21.3L12 18L5.8 21.3L7 14.4L2 9.6L9 8.7Z"),
    Heart("M12 21C7 17 2 13 2 8C2 2 9 1 12 6C15 1 22 2 22 8C22 13 17 17 12 21Z"),
    Clock("M21 12A9 9 0 1 1 3 12A9 9 0 1 1 21 12ZM12 7V12L15.5 14"),
    Check("M4 12L9 17L20 6"),
    Edit("M4 16L17 3L21 7L8 20L3 21ZM14 6L18 10"),
    Close("M6 6L18 18M6 18L18 6"),
    ChevronRight("M9 5L16 12L9 19"),
    ChevronDown("M6 9L12 15L18 9"),
    Unfold("M7 9L12 4L17 9M7 15L12 20L17 15"),
    Filter("M3 5H21M6 12H18M10 19H14"),
    Sun("M17 12A5 5 0 1 1 7 12A5 5 0 1 1 17 12M12 2V4M12 20V22M2 12H4M20 12H22M5 5L6.5 6.5M17.5 17.5L19 19M5 19L6.5 17.5M17.5 6.5L19 5"),
    Moon("M21 14A9.2 9.2 0 1 1 10 3A8.4 8.4 0 0 0 21 14Z"),
    System("M3 4H21V17H3ZM12 17V21M8 21H16"),
    Calendar("M4 5H20V21H4ZM8 3V7M16 3V7M4 10H20M8 14H10M14 14H16M8 17H10"),
    Library("M4 4V20M9 4V20M14 5L19 20M13 5L17 4L22 19L18 20Z"),
    Play("M7 4L20 12L7 20Z"),
    Sort("M6 3V21M2 7L6 3L10 7M18 3V21M14 17L18 21L22 17"),
    Trash("M3 6H21M9 6V3H15V6M5 6L6 21H18L19 6M10 10V17M14 10V17"),
    Refresh("M4 9A8.5 8.5 0 0 1 19 7L21 10M21 5V10H16M20 15A8.5 8.5 0 0 1 5 17L3 14M3 19V14H8"),
    Info("M21 12A9 9 0 1 1 3 12A9 9 0 1 1 21 12ZM12 11V16M12 8V8.2"),
    Download("M12 3V16M7 11L12 16L17 11M4 16V21H20V16"),
    ArrowRight("M4 12H20M13 5L20 12L13 19"),
}

@Composable
internal fun StitchIcon(glyph: Glyph, modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) {
    val path = remember(glyph) { PathParser().parsePathString(glyph.outline).toPath() }
    Canvas(modifier.size(20.dp)) {
        scale(size.minDimension / 24f, pivot = androidx.compose.ui.geometry.Offset.Zero) {
            if (glyph == Glyph.Star) drawPath(path, tint)
            else drawPath(path, tint, style = Stroke(if (glyph == Glyph.More) 3f else 1.8f,
                cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
