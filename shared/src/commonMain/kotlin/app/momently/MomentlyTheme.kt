package app.momently

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.dp

internal val Gutter = 20.dp
internal val Gap = 12.dp
internal val PanelShape = RoundedCornerShape(16.dp)

private val Day = lightColorScheme(
    primary = Color(0xFF19604C), onPrimary = Color.White,
    primaryContainer = Color(0xFFD9EEE3), onPrimaryContainer = Color(0xFF10392D),
    secondaryContainer = Color(0xFFD9EEE3), onSecondaryContainer = Color(0xFF10392D),
    surface = Color(0xFFFAFAF7), onSurface = Color(0xFF202824),
    surfaceContainer = Color(0xFFEEF1EB), onSurfaceVariant = Color(0xFF53635B),
    outlineVariant = Color(0xFFD8DFDA), error = Color(0xFFA12820),
)

private val Night = darkColorScheme(
    primary = Color(0xFF8DD7BB), onPrimary = Color(0xFF0B3025),
    primaryContainer = Color(0xFF204639), onPrimaryContainer = Color(0xFFC1F2DC),
    secondaryContainer = Color(0xFF204639), onSecondaryContainer = Color(0xFFC1F2DC),
    surface = Color(0xFF131A17), onSurface = Color(0xFFE6EEE9),
    surfaceContainer = Color(0xFF1E2924), onSurfaceVariant = Color(0xFFB4C6BB),
    outlineVariant = Color(0xFF35463D), error = Color(0xFFFFB4AB),
)

@Composable
internal fun MomentlyTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Night else Day, content = content)
}

/** A decorative frame of film; never displayed as a movie poster. */
@Composable
internal fun FilmFrame() {
    Canvas(Modifier.widthIn(max = 380.dp).aspectRatio(2.15f).clip(PanelShape)) {
        val w = size.width
        val h = size.height
        drawRect(Brush.verticalGradient(listOf(Color(0xFFE8AC78), Color(0xFFFAE1B9))))
        drawCircle(Color(0xFFFFF2D2), h * .18f, Offset(w * .66f, h * .44f))
        fun ridge(color: Long, vararg heights: Float) {
            val path = Path().apply {
                moveTo(0f, h)
                heights.forEachIndexed { index, y -> lineTo(index * w / heights.lastIndex, y * h) }
                lineTo(w, h)
                close()
            }
            drawPath(path, Color(color))
        }
        ridge(0xFF91A090, .49f, .35f, .46f, .40f, .53f, .62f, .56f, .49f, .52f, .39f)
        ridge(0xFF426C61, .41f, .53f, .62f, .70f, .61f, .64f, .56f, .44f)
        ridge(0xFF174C40, .54f, .60f, .73f, .77f, .74f, .80f, .69f, .63f)
        val ink = Color(0xFF12342F)
        ridge(0xFF12342F, .80f, .81f, .87f, .91f, .83f, .81f, .67f)
        for (y in listOf(0f, .9f)) {
            drawRect(ink, Offset(0f, y * h), Size(w, .1f * h))
            repeat(16) { i ->
                drawRect(Color(0xFFD4DED3), Offset((i + .27f) * w / 16, (y + .03f) * h), Size(.055f * h, .04f * h))
            }
        }
    }
}
