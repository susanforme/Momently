package app.momently

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.momently.media.MediaKind
import app.momently.media.MediaRef
import app.momently.resources.*
import kotlinx.datetime.LocalDate
import org.jetbrains.compose.resources.stringResource

internal class ShelfCaption(
    val subtitle: String,
    val rating: Int?,
    val favorite: Boolean,
    val date: LocalDate?,
    val progress: Float? = null,
    val year: Int? = null,
    val useArtwork: Boolean = true,
    val playTime: String? = null,
)

private val MediaRef.ratio get() = if (kind == MediaKind.MUSIC) 1f else 2f / 3f
private val TileCorner = RoundedCornerShape(12.dp)

@Composable
private fun CaptionMeta(caption: ShelfCaption) {
    if (caption.date == null && caption.rating == null && caption.playTime == null) return
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        caption.date?.let { date ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                StitchIcon(Glyph.Clock, Modifier.size(14.dp), muted)
                Text(CollectionDate(date), color = muted, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (caption.playTime != null && caption.rating == null) {
            Text(stringResource(Res.string.shelf_unrated), color = muted, style = MaterialTheme.typography.bodySmall)
        }
        caption.rating?.let { rating ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                CollectionScore(rating)
            }
        }
    }
}

@Composable
internal fun ShelfRows(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = TileCorner, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
    ) {
        Column(Modifier.fillMaxWidth(), content = content)
    }
}

@Composable
internal fun ShelfProgress(fraction: Float) {
    val shape = RoundedCornerShape(4.dp)
    Box(Modifier.fillMaxWidth().height(6.dp).clip(shape).background(MaterialTheme.colorScheme.surfaceContainerLow)
        .semantics { progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f) }) {
        Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().clip(shape).background(MaterialTheme.colorScheme.primary))
    }
}

@Composable
private fun ShelfYear(year: Int) {
    Text(year.toString(), style = MaterialTheme.typography.labelMedium,
        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun ShelfTitle(title: String, favorite: Boolean, detail: Boolean, grid: Boolean, year: Int?, hovered: Boolean) {
    val lines = if (grid && !LocalShellCompact.current) 1 else 2
    val marquee = hovered && grid && lines == 1 && !LocalReducedMotion.current
    val stackYear = year != null && layoutFontScale > 1.2f
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            title, Modifier.weight(1f).then(if (detail) Modifier.semantics { heading() } else Modifier)
                .then(if (marquee) Modifier.basicMarquee() else Modifier),
            style = if (detail) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = if (detail) Int.MAX_VALUE else lines,
            overflow = TextOverflow.Ellipsis,
        )
        if (year != null && !stackYear) ShelfYear(year)
        if (favorite) {
            val favoriteLabel = stringResource(Res.string.favorite_label)
            StitchIcon(Glyph.Heart, Modifier.size(16.dp).semantics { contentDescription = favoriteLabel },
                MaterialTheme.colorScheme.tertiary)
        }
    }
    if (year != null && stackYear) ShelfYear(year)
}

@Composable
private fun ShelfText(
    title: String, caption: ShelfCaption, detail: Boolean, modifier: Modifier, grid: Boolean = false, hovered: Boolean = false,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(if (detail) 8.dp else 4.dp)) {
        ShelfTitle(title, caption.favorite && !grid, detail, grid, caption.year, hovered)
        Text(caption.subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = if (detail) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall,
            maxLines = if (detail) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis)
        if (!detail) caption.progress?.let { ShelfProgress(it) }
        CaptionMeta(caption)
    }
}

@Composable
private fun ShelfArtwork(ref: MediaRef, title: String, caption: ShelfCaption, modifier: Modifier) {
    if (caption.useArtwork) MediaArtwork(ref, title, modifier)
    else ArtworkFallback(ref.kind, title, modifier)
}

@Composable
internal fun ShelfIdentity(ref: MediaRef, title: String, caption: ShelfCaption) {
    val artwork = Modifier.width(if (ref.kind == MediaKind.MUSIC) 96.dp else 80.dp)
        .aspectRatio(ref.ratio).shadow(2.dp, TileCorner).clip(TileCorner)
    if (layoutFontScale > 1.25f) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ShelfArtwork(ref, title, caption, artwork)
            ShelfText(title, caption, true, Modifier.fillMaxWidth())
        }
    } else {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ShelfArtwork(ref, title, caption, artwork)
            ShelfText(title, caption, true, Modifier.weight(1f))
        }
    }
}

@Composable
internal fun ShelfTile(
    ref: MediaRef, title: String, caption: ShelfCaption, grid: Boolean, modifier: Modifier,
    tag: String = "entry-${ref.id}", open: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Surface(
        onClick = open, modifier = modifier.fillMaxWidth().testTag(tag),
        interactionSource = interaction,
        shape = TileCorner,
        color = if (hovered && !grid) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surfaceContainerLowest,
    ) {
        if (grid) {
            Column(verticalArrangement = Arrangement.spacedBy(if (LocalShellCompact.current || ref.kind == MediaKind.MUSIC) 6.dp else 8.dp)) {
                Box {
                    ShelfArtwork(ref, title, caption, Modifier.fillMaxWidth().aspectRatio(ref.ratio)
                        .shadow(if (hovered) 6.dp else 2.dp, TileCorner).clip(TileCorner))
                    caption.playTime?.let { duration ->
                        Surface(Modifier.align(Alignment.TopStart).padding(8.dp), shape = RoundedCornerShape(4.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = .94f)) {
                            Text(duration, Modifier.padding(horizontal = 6.dp, vertical = 3.dp).testTag("tileTime-" + ref.id),
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                        }
                    }
                    if (caption.favorite) {
                        val label = stringResource(Res.string.favorite_label)
                        Surface(Modifier.align(Alignment.TopEnd).padding(8.dp), shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = .94f)) {
                            StitchIcon(Glyph.Heart, Modifier.padding(6.dp).size(16.dp)
                                .semantics { contentDescription = label })
                        }
                    }
                }
                ShelfText(title, caption, false, Modifier.fillMaxWidth(), grid = true, hovered = hovered)
            }
        } else {
            Row(
                Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ShelfArtwork(ref, title, caption, Modifier.height(68.dp).aspectRatio(ref.ratio).clip(RoundedCornerShape(6.dp)))
                ShelfText(title, caption, false, Modifier.weight(1f))
                caption.playTime?.let { Text(it, style = MaterialTheme.typography.labelMedium) }
                StitchIcon(Glyph.ChevronRight, Modifier.size(16.dp), MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
