package app.momently

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.momently.media.MediaKind
import app.momently.resources.*
import kotlinx.datetime.LocalDate
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun ExperienceCard(kind: MediaKind, count: Int, latest: LocalDate?, tag: String, onLog: () -> Unit) {
    val (summary, action) = when (kind) {
        MediaKind.MOVIE, MediaKind.SERIES -> Res.string.record_viewings to Res.string.record_watch
        MediaKind.GAME -> Res.string.record_sessions to Res.string.record_play
        MediaKind.MUSIC -> Res.string.record_listens to Res.string.record_listen
    }
    val colors = MaterialTheme.colorScheme
    val movie = kind == MediaKind.MOVIE
    val rewatch = movie && count > 0
    Surface(shape = if (movie) MaterialTheme.shapes.extraLarge else PanelShape, color = colors.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
        FlowRow(Modifier.padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.padding(end = 12.dp)) {
                if (!rewatch) Text(stringResource(summary, count), style = MaterialTheme.typography.titleMedium)
                if (count > 0) {
                    val date = latest?.let { CollectionDate(it) } ?: stringResource(Res.string.unknown_date)
                    if (rewatch) Text(stringResource(Res.string.drawer_last_watch, date),
                        style = MaterialTheme.typography.titleMedium)
                    else Text(stringResource(Res.string.record_latest, date),
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
            }
            StitchButton(onLog, Modifier.heightIn(min = if (movie && !LocalShellCompact.current) 36.dp else 48.dp).testTag(tag),
                shape = if (movie) MaterialTheme.shapes.large else MaterialTheme.shapes.small,
                contentPadding = PaddingValues(horizontal = 16.dp)) {
                if (!movie) {
                    StitchIcon(Glyph.Plus, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                }
                Text(stringResource(if (rewatch) Res.string.rewatch else action))
            }
        }
    }
}

@Composable
internal fun ExperienceHistory(
    kind: MediaKind, count: Int, tag: String, expanded: Boolean,
    removed: Boolean = false, onToggle: () -> Unit,
) {
    val label = if (removed) Res.string.manage_removed else when (kind) {
        MediaKind.MOVIE, MediaKind.SERIES -> Res.string.history_label
        MediaKind.GAME -> Res.string.game_history
        MediaKind.MUSIC -> Res.string.music_history
    }
    val state = stringResource(if (expanded) Res.string.record_expanded else Res.string.record_collapsed)
    val canExpand = count > 0
    val interaction = if (canExpand) {
        Modifier.semantics { stateDescription = state }.clickable(role = Role.Button, onClick = onToggle)
    } else Modifier.semantics(mergeDescendants = true) {}
    val movie = kind == MediaKind.MOVIE && !removed
    val countLabel = if (movie) stringResource(Res.string.film_watch_count, count) else count.toString()
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag).then(interaction),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(label), Modifier.weight(1f),
            style = if (movie) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleMedium)
        Text(countLabel, style = if (movie) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
            fontFamily = if (movie) FontFamily.Monospace else null, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (canExpand) StitchIcon(Glyph.ChevronRight, Modifier.size(18.dp).rotate(if (expanded) 90f else 0f))
    }
}
