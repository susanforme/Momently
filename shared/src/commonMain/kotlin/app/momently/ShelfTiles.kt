package app.momently

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsFocusedAsState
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
import androidx.compose.ui.semantics.stateDescription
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
    val platforms: List<String> = emptyList(),
)

private val MediaRef.ratio get() = if (kind == MediaKind.MUSIC) 1f else 2f / 3f
private val TileCorner = RoundedCornerShape(12.dp)

@Composable
private fun CaptionMeta(caption: ShelfCaption, grid: Boolean, music: Boolean) {
    if (caption.date == null && caption.rating == null && caption.playTime == null) return
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val spacing = if (music) Modifier.padding(top = 2.dp) else Modifier
    if (grid && layoutFontScale <= 1.25f && (caption.date != null || caption.rating != null)) {
        PosterMeta(caption.date?.let { CollectionDate(it) }, caption.rating, spacing)
        return
    }
    FlowRow(
        modifier = spacing.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        caption.date?.let { date ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                StitchIcon(Glyph.Clock, Modifier.size(14.dp), muted)
                Text(CollectionDate(date), color = muted, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (caption.playTime != null && caption.rating == null && caption.date == null) {
            Text(stringResource(Res.string.shelf_unrated), color = muted, style = MaterialTheme.typography.bodySmall)
        }
        caption.rating?.let { rating ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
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
private fun ShelfYear(year: Int, modifier: Modifier = Modifier) {
    Text(year.toString(), modifier, style = MaterialTheme.typography.labelMedium,
        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun ShelfTitle(
    title: String, favorite: Boolean, detail: Boolean, grid: Boolean, year: Int?, reveal: Boolean, lines: Int,
) {
    val marquee = reveal && grid && lines == 1 && allowTitleMarquee
    val stackYear = year != null && layoutFontScale > 1.2f
    Row(verticalAlignment = if (grid && lines == 2) Alignment.Top else Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            title, Modifier.weight(1f).then(if (detail) Modifier.semantics { heading() } else Modifier)
                .then(if (marquee) Modifier.basicMarquee() else Modifier),
            style = if (detail) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = if (detail || reveal && !marquee) Int.MAX_VALUE else lines,
            overflow = TextOverflow.Ellipsis,
        )
        if (year != null && !stackYear) ShelfYear(year, if (grid && lines == 2) Modifier.padding(top = 2.dp) else Modifier)
        if (favorite) {
            val favoriteLabel = stringResource(Res.string.favorite_label)
            StitchIcon(Glyph.Heart, Modifier.size(16.dp).semantics { contentDescription = favoriteLabel },
                MaterialTheme.colorScheme.tertiary)
        }
    }
    if (year != null && stackYear) ShelfYear(year)
}

@Composable
private fun CompactGameMeta(caption: ShelfCaption) {
    val colors = MaterialTheme.colorScheme
    val platforms = caption.platforms
    val unknown = stringResource(Res.string.stats_unknown_platform)
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.align(Alignment.CenterVertically).semantics {
            contentDescription = platforms.joinToString(" · ").ifBlank { unknown }
        }, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (platforms.isEmpty()) StitchIcon(Glyph.Game, Modifier.size(16.dp), colors.onSurfaceVariant)
            platforms.forEach { ArchivePlatformLogo(it, Modifier.size(16.dp)) }
        }
        if (caption.rating != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                CollectionScore(caption.rating, showScale = false)
            }
        } else Text(stringResource(Res.string.shelf_unrated), color = colors.onSurfaceVariant,
            style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun ShelfText(
    title: String, caption: ShelfCaption, detail: Boolean, modifier: Modifier, gridKind: MediaKind? = null, reveal: Boolean = false,
) {
    val compact = LocalShellCompact.current
    val game = gridKind == MediaKind.GAME
    val grid = gridKind != null
    val music = gridKind == MediaKind.MUSIC
    val lines = if (!grid || compact && gridKind == MediaKind.SERIES || layoutFontScale > 1.25f) 2 else 1
    Column(modifier, verticalArrangement = Arrangement.spacedBy(if (detail) 8.dp else if (music) 2.dp else 4.dp)) {
        ShelfTitle(title, caption.favorite && !grid, detail, grid, caption.year.takeUnless { compact && game },
            reveal, lines)
        if (compact && game) {
            CompactGameMeta(caption)
        } else {
            if (!grid || music || caption.date == null) {
                Text(caption.subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = if (detail) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall,
                    maxLines = if (detail) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis)
            }
            if (!detail && !grid) caption.progress?.let { ShelfProgress(it) }
            CaptionMeta(caption, grid, music)
        }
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
    val focused by interaction.collectIsFocusedAsState()
    val raised = hovered || focused
    val compact = LocalShellCompact.current
    val favorite = if (caption.favorite) stringResource(Res.string.favorite_label) else null
    val colors = MaterialTheme.colorScheme
    val row = if (grid) Modifier else Modifier.clip(TileCorner)
        .background(if (raised) colors.surfaceContainerLow else colors.surfaceContainerLowest)
        .then(if (focused) Modifier.border(2.dp, colors.primary, TileCorner) else Modifier)
    Box(
        modifier.fillMaxWidth().testTag(tag).then(row).pointerHoverIcon(PointerIcon.Hand).semantics {
            if (grid) {
                val metadata = listOfNotNull(caption.subtitle.takeUnless { ref.kind == MediaKind.MUSIC },
                    favorite, caption.playTime.takeUnless { compact || raised })
                if (metadata.isNotEmpty()) stateDescription = metadata.joinToString(" · ")
            }
        }.clickable(interactionSource = interaction, indication = LocalIndication.current, role = Role.Button, onClick = open),
    ) {
        if (grid) {
            Column(verticalArrangement = Arrangement.spacedBy(if (!compact && ref.kind == MediaKind.GAME) 8.dp else 6.dp)) {
                Box {
                    ShelfArtwork(ref, title, caption, Modifier.fillMaxWidth().aspectRatio(ref.ratio)
                        .shadow(if (raised) 6.dp else 2.dp, TileCorner).clip(TileCorner)
                        .then(if (focused) Modifier.border(2.dp, colors.primary, TileCorner) else Modifier))
                    if (compact || raised) caption.playTime?.let { duration ->
                        Surface(Modifier.align(Alignment.TopStart).padding(8.dp), shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = .94f)) {
                            Text(duration, Modifier.padding(horizontal = 6.dp, vertical = 2.dp).testTag("tileTime-" + ref.id),
                                style = MaterialTheme.typography.labelMedium,
                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                        }
                    }
                    if (raised && caption.favorite) {
                        Surface(Modifier.align(Alignment.TopEnd).padding(8.dp), shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = .94f)) {
                            StitchIcon(Glyph.Heart, Modifier.padding(6.dp).size(16.dp))
                        }
                    }
                }
                ShelfText(title, caption, false, Modifier.fillMaxWidth(), gridKind = ref.kind, reveal = raised && !compact)
            }
        } else {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = if (compact) 0.dp else 12.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val shape = RoundedCornerShape(8.dp)
                ShelfArtwork(ref, title, caption, Modifier.height(60.dp).aspectRatio(ref.ratio).shadow(2.dp, shape).clip(shape))
                ShelfText(title, caption, false, Modifier.weight(1f))
                caption.playTime?.let { Text(it, style = MaterialTheme.typography.labelMedium) }
                StitchIcon(Glyph.ChevronRight, Modifier.size(18.dp), MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
