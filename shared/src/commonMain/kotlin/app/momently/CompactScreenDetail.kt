package app.momently

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.momently.media.*
import app.momently.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun CompactScreenBar(
    title: String, back: String, backTag: String, backModifier: Modifier, close: () -> Unit,
    action: String, tag: String, icon: Glyph, enabled: Boolean, click: () -> Unit, movie: Boolean,
) {
    val large = layoutFontScale > 1.25f
    Column(Modifier.fillMaxWidth().testTag("screenBar")) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 2.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically) {
            StitchIconButton(close, backModifier.testTag(backTag).semantics { contentDescription = back }) {
                StitchIcon(Glyph.Back, Modifier.size(20.dp))
            }
            if (!large) ScreenHeading(title, movie, Modifier.weight(1f).padding(end = 8.dp))
            else Spacer(Modifier.weight(1f))
            Surface(onClick = click, modifier = Modifier.testTag(tag).semantics { role = Role.Button },
                enabled = enabled, shape = PanelShape, color = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary) {
                Row(Modifier.heightIn(min = 32.dp).padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    StitchIcon(icon, Modifier.size(16.dp))
                    Text(action, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        if (large) ScreenHeading(title, movie, Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp))
        HorizontalDivider()
    }
}

@Composable
private fun ScreenHeading(title: String, movie: Boolean, modifier: Modifier) {
    Text(title, modifier.testTag(if (movie) "movieHeading" else "entryTitle").semantics { heading() },
        maxLines = if (layoutFontScale > 1.25f) 2 else 1, overflow = TextOverflow.Ellipsis,
        style = MaterialTheme.typography.titleMedium)
}

@Composable
internal fun CompactScreenHero(
    ref: MediaRef, title: String, status: String, rating: Int?, year: Int?, original: String?,
    credit: String?, overview: String?, metrics: List<DetailMetric>, modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val muted = colors.onSurfaceVariant
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MediaArtwork(ref, title, Modifier.width(if (layoutFontScale > 1.25f) 72.dp else 96.dp)
                .aspectRatio(2f / 3).shadow(2.dp, PanelShape).clip(PanelShape))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
                    itemVerticalAlignment = Alignment.CenterVertically) {
                    val badge = Modifier.background(colors.surfaceContainerLow, CircleShape)
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                    if (status.isNotBlank()) Text(status, Modifier.background(colors.surfaceContainer, CircleShape)
                        .border(1.dp, colors.outlineVariant, CircleShape).padding(horizontal = 8.dp, vertical = 2.dp),
                        style = type.labelSmall)
                    year?.let { Text(it.toString(), badge, style = type.labelSmall, fontFamily = FontFamily.Monospace) }
                    rating?.let {
                        Row(badge, horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                            StitchIcon(Glyph.Star, Modifier.size(13.dp), colors.secondary)
                            Text(personalRatingScale.label(it), style = type.labelSmall, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
                if (!original.isNullOrBlank() && original != title) Text(original, style = type.bodySmall, color = muted)
                if (!credit.isNullOrBlank()) Text(credit, style = type.bodySmall, color = muted)
                if (!overview.isNullOrBlank()) {
                    var expanded by rememberSaveable(ref.id) { mutableStateOf(false) }
                    var overflow by remember(ref, overview) { mutableStateOf(false) }
                    val toggle = stringResource(if (expanded) Res.string.archive_collapse else Res.string.archive_expand)
                    Text(overview, Modifier.testTag(if (ref.kind == MediaKind.MOVIE) "filmSynopsis" else "seriesSynopsis")
                        .then(if (overflow || expanded) Modifier.clickable(onClickLabel = toggle, role = Role.Button) {
                            expanded = !expanded
                        } else Modifier),
                        maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis,
                        style = type.bodySmall, color = muted, onTextLayout = { if (!expanded) overflow = it.hasVisualOverflow })
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = if (maxWidth >= 272.dp * layoutFontScale) 2 else 1
            metrics.chunked(columns).let { rows ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    rows.forEach { line ->
                        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            line.forEach { metric ->
                                Column(Modifier.weight(1f).fillMaxHeight().semantics(mergeDescendants = true) {}
                                    .background(colors.surfaceContainerLow, PanelShape).border(1.dp, colors.outlineVariant, PanelShape)
                                    .padding(12.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                                    Text(metric.label, style = type.labelSmall, color = muted)
                                    Text(metric.value, style = if (metric.icon == Glyph.Calendar)
                                        type.labelMedium.copy(fontFamily = FontFamily.Monospace) else type.headlineMedium)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ScreenDetailTabs(tabs: List<DetailTab>, selected: Int, onSelect: (Int) -> Unit) {
    if (!LocalShellCompact.current) return DesktopDetailTabs(tabs, selected, onSelect)
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxWidth()) {
        HorizontalDivider(Modifier.align(Alignment.BottomCenter))
        Row(Modifier.fillMaxWidth().selectableGroup().height(IntrinsicSize.Min)) {
            tabs.forEachIndexed { index, tab ->
                val active = selected == index
                Box(Modifier.weight(1f).fillMaxHeight().heightIn(min = 48.dp).testTag(tab.tag)
                    .selectable(active, role = Role.Tab) { onSelect(index) }, contentAlignment = Alignment.Center) {
                    Text(tab.label, Modifier.padding(horizontal = 2.dp, vertical = 10.dp),
                        textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium,
                        color = if (active) colors.onSurface else colors.onSurfaceVariant)
                    if (active) HorizontalDivider(Modifier.align(Alignment.BottomCenter), thickness = 2.dp, color = colors.primary)
                }
            }
        }
    }
}

@Composable
internal fun CompactProfile(
    title: String, first: Pair<String, String>, last: Pair<String, String>,
    note: String, noteTag: String, editTag: String, edit: () -> Unit,
    actions: @Composable RowScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    ShelfRows {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f).semantics { heading() }, style = type.titleMedium)
                actions()
            }
            FlowRow(Modifier.fillMaxWidth(), maxItemsInEachRow = if (layoutFontScale > 1.25f) 1 else 2,
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((label, value) in listOf(first, last)) {
                    Column(Modifier.weight(1f).background(colors.surfaceContainerLow, PanelShape).padding(8.dp)
                        .semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(label, style = type.labelSmall, color = colors.onSurfaceVariant)
                        Text(value, style = type.labelMedium, fontFamily = FontFamily.Monospace)
                    }
                }
            }
            val editLabel = stringResource(Res.string.movie_page_edit_notes)
            Column(Modifier.fillMaxWidth().background(colors.surfaceContainerLow, PanelShape).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(Res.string.movie_page_notes), Modifier.weight(1f), style = type.labelSmall,
                        color = colors.onSurfaceVariant)
                    StitchIconButton(edit, Modifier.testTag(editTag).semantics { contentDescription = editLabel }) {
                        StitchIcon(Glyph.Edit, Modifier.size(16.dp), colors.onSurfaceVariant)
                    }
                }
                Text(note.ifBlank { "—" }, Modifier.testTag(noteTag), style = type.bodySmall)
            }
        }
    }
}

@Composable
internal fun CompactWatch(
    rowTag: String, editTag: String, caption: String, date: String, duration: String?, edit: () -> Unit,
) {
    val label = stringResource(Res.string.edit_watch)
    Box(Modifier.fillMaxWidth().testTag(rowTag)) {
        Row(Modifier.fillMaxWidth().testTag(editTag).clickable(onClickLabel = label, role = Role.Button, onClick = edit)
            .heightIn(min = 48.dp).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                if (caption.isNotBlank()) Text(caption, style = MaterialTheme.typography.bodySmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(date, style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (duration != null) Text(duration, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
        }
    }
}

@Composable
internal fun CompactSourceRow(
    name: String, mark: SourceMark?, summary: String, modifier: Modifier = Modifier,
    badge: String? = null, trailing: @Composable () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Row(modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (mark != null) SourceBadge(mark, compact = false)
        else Box(Modifier.size(36.dp).background(colors.surfaceContainerLow, PanelShape), contentAlignment = Alignment.Center) {
            StitchIcon(Glyph.Backup, Modifier.size(18.dp), colors.onSurfaceVariant)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(name, Modifier.weight(1f, fill = false), style = type.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (badge != null) Text(badge, Modifier.background(colors.surfaceContainerLow, MaterialTheme.shapes.small)
                    .padding(horizontal = 6.dp, vertical = 2.dp), style = type.labelSmall, color = colors.onSurfaceVariant)
            }
            if (summary.isNotBlank()) Text(summary, maxLines = 1, overflow = TextOverflow.Ellipsis, style = type.labelSmall,
                color = colors.onSurfaceVariant, fontFamily = FontFamily.Monospace)
        }
        trailing()
    }
}

@Composable
internal fun CompactMovieEdition(
    edition: MovieEdition, profileName: String?, mark: SourceMark?, records: List<Watch>, edit: () -> Unit,
) {
    val cut = edition.details
    val description = listOfNotNull(profileName, cut.fileRef).joinToString(" · ")
    val runtime = cut.runtimeMinutes?.let { stringResource(Res.string.duration_minutes, it.toString()) }
    CompactSourceRow(cut.name, mark, description, Modifier.testTag("movieCut-" + edition.id)
        .clickable(onClickLabel = stringResource(Res.string.edit_label), role = Role.Button, onClick = edit), runtime) {
        Column(horizontalAlignment = Alignment.End) {
            Text(stringResource(Res.string.record_viewings, records.size), style = MaterialTheme.typography.labelSmall)
            records.mapNotNull { it.date }.maxOrNull()?.let {
                Text(CollectionDate(it), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
