package app.momently

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.momently.media.*
import app.momently.resources.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock

private fun sessionMinutes(hours: String, minutes: String): Int? {
    val h = hours.ifBlank { "0" }.toIntOrNull()?.takeIf { it >= 0 } ?: return null
    val m = minutes.ifBlank { "0" }.toIntOrNull()?.takeIf { it in 0..59 } ?: return null
    return (h * 60L + m).takeIf { it in 1L..Int.MAX_VALUE }?.toInt()
}

@Composable
internal fun SessionEditor(
    library: GameLibrary, game: Game, session: GameSession?, dismiss: () -> Unit, targets: List<Game> = emptyList(),
) {
    val compact = LocalShellCompact.current
    val today = Clock.System.todayIn(TimeZone.currentSystemDefault())
    val versions = targets.ifEmpty { listOf(game) }
    var selectedId by rememberSaveable(game.id) { mutableStateOf(game.id) }
    val target = versions.find { it.id == selectedId }
    val initialDay = rememberSaveable { (session?.date ?: today).toString() }
    val initialTime = session?.startedAt?.toString()?.take(5).orEmpty()
    val initialHours = session?.let { (it.minutes / 60).toString() }.orEmpty()
    val initialMinutes = session?.let { (it.minutes % 60).toString() }.orEmpty()
    val dayField = rememberTextFieldState(initialDay)
    val day = dayField.text.toString()
    val clockField = rememberTextFieldState(initialTime)
    val clock = clockField.text.toString()
    val hoursField = rememberTextFieldState(initialHours)
    val hours = hoursField.text.toString()
    val minutesField = rememberTextFieldState(initialMinutes)
    val minutes = minutesField.text.toString()
    val noteField = rememberTextFieldState(session?.note.orEmpty())
    val note = noteField.text.toString()
    val date = runCatching { LocalDate.parse(day.trim()) }.getOrNull()?.takeIf { isValidEventDate(it, today) }
    val start = runCatching { LocalTime.parse(clock.trim()) }.getOrNull()?.takeIf { clock.trim().length == 5 }
    val badTime = clock.isNotBlank() && start == null
    val duration = sessionMinutes(hours, minutes)
    val badDuration = duration == null && (hours.isNotBlank() || minutes.isNotBlank() || session != null)
    val title = stringResource(if (session == null) Res.string.game_form_log else Res.string.game_edit_session)
    val dirty = selectedId != game.id || hours != initialHours || minutes != initialMinutes ||
        day != initialDay || clock != initialTime || note != session?.note.orEmpty()
    // The archive groups repeated holdings once. A store counter already includes local session time.
    val archive = remember(versions, today) { gameArchive(versions, today) }
    val current = archive.totalMinutes.takeIf { versions.any { it.knownPlaytimeMinutes != null } }
    val projected = when {
        target?.storeMinutes != null -> current
        duration == null -> null
        else -> archive.totalMinutes - (session?.minutes ?: 0) + duration
    }
    GameRecordDialog(title, Glyph.Clock, stringResource(Res.string.game_form_save), dirty,
        date != null && !badTime && duration != null && target != null, dismiss,
        save = {
            val playedOn = checkNotNull(date)
            val amount = checkNotNull(duration)
            if (session == null) library.logSession(checkNotNull(target).id, playedOn, amount, note, start)
            else library.editSession(session.id, playedOn, amount, note, start)
        }) {
        if (!compact || targets.isEmpty()) SessionContext(game, current)
        val candidates = if (session == null) versions else listOf(game)
        val platformNames = candidates.map { it.storeLabels().ifBlank { archivePlatformName(it.details.platform) } }
        val counts = platformNames.groupingBy { it.lowercase() }.eachCount()
        PlatformTiles(stringResource(Res.string.game_form_played_on), candidates.mapIndexed { index, owner ->
            val name = platformNames[index]
            val platform = shortPlatform(name).ifBlank { stringResource(Res.string.archive_platform_unassigned) }
            val duplicate = counts.getValue(name.lowercase()) > 1
            val label = when {
                duplicate -> listOf(platform, owner.details.edition, owner.details.device).filter { it.isNotBlank() }.joinToString(" · ")
                candidates.size == 1 && owner.details.edition.isNotBlank() -> platform + " · " + owner.details.edition
                else -> platform
            }
            PlatformTile("gameLogTarget-" + owner.id, label, name, owner.id == selectedId)
        }) { selectedId = candidates[it].id }
        if (target == null) Text(stringResource(Res.string.log_missing), color = MaterialTheme.colorScheme.error)
        GameFieldPair({
            GameField(stringResource(Res.string.game_form_date), "gameDay", dayField, hint = "YYYY-MM-DD", mono = true,
                invalid = date == null, suffix = Glyph.Calendar)
        }, {
            GameField(stringResource(Res.string.game_form_start), "gameStartTime", clockField, hint = "HH:mm", mono = true,
                invalid = badTime, suffix = Glyph.Clock)
        })
        if (date == null) Text(stringResource(Res.string.game_date_error), color = MaterialTheme.colorScheme.error)
        if (badTime) Text(stringResource(Res.string.game_form_clock_error), color = MaterialTheme.colorScheme.error)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stringResource(Res.string.game_form_duration), style = if (compact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium)
                if (projected != null) Text(
                    stringResource(if (compact) Res.string.game_form_total_short else Res.string.game_form_total,
                        mediaDuration(projected, if (compact) DurationStyle.Compact else DurationStyle.Standard)),
                    Modifier.testTag("gameProjectedTotal").semantics { liveRegion = LiveRegionMode.Polite },
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace)
            }
            GameFieldPair({
                GameField("", "gameHours", hoursField, unit = stringResource(Res.string.game_form_hours),
                    hint = "0", numeric = true, invalid = badDuration)
            }, {
                GameField("", "gameDuration", minutesField, unit = stringResource(Res.string.game_form_minutes),
                    hint = "0", numeric = true, invalid = badDuration)
            })
            SessionPresets(duration) {
                hoursField.setTextAndPlaceCursorAtEnd((it / 60).toString())
                minutesField.setTextAndPlaceCursorAtEnd((it % 60).toString())
            }
            if (badDuration) Text(stringResource(Res.string.game_form_duration_error), color = MaterialTheme.colorScheme.error)
            if (target?.storeMinutes != null) Text(stringResource(Res.string.store_overlap),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        GameField(stringResource(Res.string.game_form_note), "gameSessionNote", noteField,
            hint = stringResource(Res.string.game_form_note_hint), multiline = true)
    }
}

@Composable
private fun SessionContext(game: Game, current: Long?) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().background(colors.surfaceContainerLow, PanelShape)
        .border(1.dp, colors.outlineVariant, PanelShape).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        MediaArtwork(MediaRef(MediaKind.GAME, game.id), game.details.displayTitle,
            Modifier.size(40.dp, 56.dp).clip(MaterialTheme.shapes.extraSmall))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(game.details.displayTitle, style = MaterialTheme.typography.titleMedium)
            Text(stringResource(Res.string.game_form_current, mediaDuration(current), game.details.status.label()),
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun SessionPresets(minutes: Int?, select: (Int) -> Unit) {
    val compact = LocalShellCompact.current
    val colors = MaterialTheme.colorScheme
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (value in listOf(30, 60, 90, 120)) {
            val selected = minutes == value
            Box(Modifier.testTag("gamePreset-$value").clip(CircleShape)
                .selectable(selected, enabled = LocalGameRecordEnabled.current, role = Role.RadioButton) { select(value) }
                .heightIn(min = if (compact) 48.dp else 34.dp), contentAlignment = Alignment.Center) {
                Text(mediaDuration(value.toLong(), if (compact) DurationStyle.Compact else DurationStyle.Standard),
                    Modifier.background(if (selected) colors.surfaceContainer else colors.surfaceContainerLow, CircleShape)
                        .border(1.dp, if (selected) colors.outline else colors.outlineVariant, CircleShape)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    color = if (selected) colors.onSurface else colors.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
            }
        }
    }
}
