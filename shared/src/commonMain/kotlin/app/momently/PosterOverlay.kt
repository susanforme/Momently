package app.momently

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.momently.media.MediaKind
import app.momently.resources.Res
import app.momently.resources.my_rating
import org.jetbrains.compose.resources.stringResource

/** The poster uses light-palette ink even when the surrounding library is dark. */
@Composable
internal fun PosterOverlay(
    label: String?,
    rating: Int?,
    kind: MediaKind,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    if (label.isNullOrBlank() && rating == null) return
    val scene = LocalThemeScene.current
    val colors = StitchStyle.light
    val album = kind == MediaKind.MUSIC && !compact
    val gradient = remember(scene, album) {
        val ink = scene?.artworkShade ?: colors.primary
        Brush.verticalGradient(listOf(
            ink.copy(alpha = 0f),
            ink.copy(alpha = when { scene != null -> .45f; album -> .55f; else -> .40f }),
            ink.copy(alpha = if (scene != null || album) .90f else .85f),
        ))
    }
    val tall = kind == MediaKind.SERIES || kind == MediaKind.MUSIC
    val side = if (compact) 8.dp else 10.dp
    val mono = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace)
    Row(
        modifier.fillMaxWidth().testTag("posterOverlay").background(gradient)
            .padding(start = side, end = side,
                top = if (tall) 32.dp else if (compact) 24.dp else 28.dp,
                bottom = if (tall) side else if (compact) 6.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!label.isNullOrBlank()) {
            Text(label, Modifier.weight(1f), color = colors.onPrimary,
                style = if (kind == MediaKind.GAME || kind == MediaKind.SERIES) mono else MaterialTheme.typography.bodySmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        } else Spacer(Modifier.weight(1f))
        if (rating != null) {
            Spacer(Modifier.width(4.dp))
            StitchIcon(Glyph.Star, Modifier.size(13.dp), scene?.artworkStar ?: colors.secondaryContainer)
            Spacer(Modifier.width(4.dp))
            val scale = personalRatingScale
            val spoken = stringResource(Res.string.my_rating) + " " + scale.label(rating, decimal = true)
            Text(scale.number(rating, decimal = true), Modifier.semantics { contentDescription = spoken },
                color = colors.onPrimary, style = mono, maxLines = 1)
        }
    }
}

// Leave room for enlarged text without obscuring artwork or clipping progress.
@Composable
internal fun LargePosterMeta(label: String?, rating: Int?) {
    if (label.isNullOrBlank() && rating == null) return
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!label.isNullOrBlank()) {
            Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        rating?.let {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                CollectionScore(it)
            }
        }
    }
}
