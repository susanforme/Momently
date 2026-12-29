package app.momently

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import app.momently.media.MediaKind

/** An abstract sleeve for unillustrated records, never persisted as provider artwork. */
@Composable
internal fun ArtworkFallback(kind: MediaKind, title: String, modifier: Modifier) {
    val palette = MaterialTheme.colorScheme
    val seed = title.hashCode().ushr(1)
    val ink = when (seed % 4) {
        0 -> palette.secondary
        1 -> palette.tertiary
        else -> palette.onSurfaceVariant
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            drawRect(palette.surfaceContainerLow)
            drawRect(Brush.linearGradient(listOf(ink.copy(.06f), ink.copy(.27f))))
            val origin = Offset(if (seed % 3 == 0) .08f * w else .94f * w, (.78f + seed % 20 * .01f) * h)
            repeat(10) {
                drawCircle(ink.copy(.12f), w * (.22f + it * .045f), origin, style = Stroke(w * .008f))
            }
        }
        val glyph = when (kind) {
            MediaKind.GAME -> Glyph.Game
            MediaKind.SERIES -> Glyph.Series
            MediaKind.MOVIE -> Glyph.Movie
            MediaKind.MUSIC -> Glyph.Music
        }
        StitchIcon(glyph, Modifier.fillMaxWidth(.24f).aspectRatio(1f), ink)
    }
}
