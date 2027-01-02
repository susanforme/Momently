package app.momently

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.momently.media.MediaKind
import app.momently.media.MediaRef
import app.momently.resources.*
import org.jetbrains.compose.resources.stringResource

internal data class DetailTab(val label: String, val icon: Glyph, val tag: String)
internal data class DetailMetric(val icon: Glyph, val label: String, val value: String)

@Composable
internal fun DesktopDetailHeader(
    title: String, backTag: String, onBack: () -> Unit, onEdit: () -> Unit, editTag: String,
    action: String, actionTag: String, onAction: () -> Unit, enabled: Boolean = true, kind: MediaKind = MediaKind.MOVIE,
    backModifier: Modifier = Modifier, extra: @Composable RowScope.() -> Unit = {},
) {
    val back = stringResource(if (kind == MediaKind.MOVIE) Res.string.back_library else Res.string.detail_back_series)
    if (LocalShellCompact.current) {
        val movie = kind == MediaKind.MOVIE
        CompactScreenBar(title, back, backTag, backModifier, onBack, action, actionTag,
            if (movie) Glyph.Plus else Glyph.Check, enabled, onAction, movie)
        return
    }
    FlowRow(Modifier.fillMaxWidth().padding(start = 18.dp, end = 24.dp, top = 16.dp, bottom = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.weight(1f).widthIn(min = 140.dp).align(Alignment.CenterVertically),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StitchIconButton(onBack, backModifier.size(32.dp).testTag(backTag).semantics { contentDescription = back }) {
                StitchIcon(Glyph.Back, Modifier.size(20.dp))
            }
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(Modifier.align(Alignment.CenterVertically).stitchHorizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            extra()
            SettingsAction(stringResource(Res.string.add_change), editTag, Glyph.Edit, click = onEdit)
            SettingsAction(action, actionTag, if (kind == MediaKind.MOVIE) Glyph.Plus else Glyph.Check,
                filled = true, enabled = enabled, click = onAction)
        }
    }
    HorizontalDivider()
}

@Composable
internal fun DesktopDetailTabs(tabs: List<DetailTab>, selected: Int, onSelect: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxWidth()) {
        HorizontalDivider(Modifier.align(Alignment.BottomCenter))
        Row(Modifier.stitchHorizontalScroll(rememberScrollState()).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            tabs.forEachIndexed { index, item ->
                val active = selected == index
                val interaction = remember { MutableInteractionSource() }
                val hovered by interaction.collectIsHoveredAsState()
                val focused by interaction.collectIsFocusedAsState()
                val ink = if (active || hovered || focused) colors.onSurface else colors.onSurfaceVariant
                Box(Modifier.width(IntrinsicSize.Max).testTag(item.tag).pointerHoverIcon(PointerIcon.Hand)
                    .then(if (focused) Modifier.background(colors.focusFill, MaterialTheme.shapes.small) else Modifier)
                    .selectable(active, interaction, indication = null, role = Role.Tab) { onSelect(index) }) {
                    Row(Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        StitchIcon(item.icon, Modifier.size(16.dp), ink)
                        Text(item.label, style = MaterialTheme.typography.labelMedium, color = ink)
                    }
                    if (active) HorizontalDivider(Modifier.align(Alignment.BottomCenter), thickness = 2.dp, color = ink)
                }
            }
        }
    }
}

@Composable
internal fun DesktopDetailHero(
    ref: MediaRef, title: String, status: String, rating: Int?, year: Int?,
    original: String?, credit: String?, overview: String?, metrics: List<DetailMetric>, modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    if (LocalShellCompact.current) {
        CompactScreenHero(ref, title, status, rating, year, original, credit, overview, metrics, modifier)
        return
    }
    val type = MaterialTheme.typography
    val muted = colors.onSurfaceVariant
    val shape = MaterialTheme.shapes.large
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        MediaArtwork(ref, title, Modifier.size(160.dp, 240.dp).shadow(2.dp, shape).clip(shape))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.testTag(if (ref.kind == MediaKind.MOVIE) "movieHeading" else "entryTitle")
                        .semantics { heading() }, style = type.headlineLarge)
                    val badge = Modifier.background(colors.surfaceContainerLow, CircleShape)
                        .padding(horizontal = 10.dp, vertical = 2.dp)
                    if (status.isNotBlank()) Text(status,
                        Modifier.background(colors.surfaceContainer, CircleShape)
                            .border(1.dp, colors.outlineVariant, CircleShape).padding(horizontal = 10.dp, vertical = 2.dp),
                        style = type.labelSmall)
                    year?.let { Text(it.toString(), badge, style = type.labelMedium, fontFamily = FontFamily.Monospace) }
                    rating?.let {
                        Row(badge, horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                            CollectionScore(it)
                        }
                    }
                }
                if (!original.isNullOrBlank() && original != title) Text(original, style = type.bodyMedium, color = muted)
                if (!credit.isNullOrBlank()) Text(credit, style = type.bodySmall, color = muted)
            }
            if (!overview.isNullOrBlank()) {
                var expanded by rememberSaveable(ref.id) { mutableStateOf(false) }
                var overflow by remember(ref, overview) { mutableStateOf(false) }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(overview, maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis,
                        style = type.bodySmall, color = muted, onTextLayout = { if (!expanded) overflow = it.hasVisualOverflow })
                    if (overflow || expanded) Row(Modifier.testTag("detailDescriptionToggle")
                        .clickable(role = Role.Button) { expanded = !expanded },
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(stringResource(if (expanded) Res.string.archive_collapse else Res.string.archive_expand),
                            style = type.labelSmall, color = muted)
                        StitchIcon(Glyph.ChevronDown, Modifier.size(15.dp).rotate(if (expanded) 180f else 0f), muted)
                    }
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                val columns = when {
                    maxWidth >= 590.dp * layoutFontScale -> 4
                    maxWidth >= 280.dp * layoutFontScale -> 2
                    else -> 1
                }
                FlowRow(Modifier.fillMaxWidth(), maxItemsInEachRow = columns,
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (metric in metrics) {
                        val calendar = metric.icon == Glyph.Calendar
                        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}
                            .background(colors.surfaceContainerLow, shape).border(1.dp, colors.outlineVariant, shape)
                            .padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                StitchIcon(metric.icon, Modifier.size(16.dp), muted)
                                Text(metric.label, color = muted, style = type.labelSmall)
                            }
                            Box(Modifier.heightIn(min = 28.dp), contentAlignment = Alignment.CenterStart) {
                                Text(metric.value, style = if (calendar) type.labelMedium.copy(fontFamily = FontFamily.Monospace)
                                    else type.headlineMedium)
                            }
                        }
                    }
                }
            }
        }
    }
}
