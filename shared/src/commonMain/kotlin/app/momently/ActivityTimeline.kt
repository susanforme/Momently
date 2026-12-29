package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.datetime.LocalDate
import org.jetbrains.compose.resources.stringResource

internal data class ActivityEntry(val id: String, val date: LocalDate?, val hit: MediaHit, val minutes: Int? = null) {
    val ref get() = MediaRef(hit.kind, hit.id)
    val key get() = when (hit.kind) {
        MediaKind.MOVIE -> "film-$id"
        MediaKind.GAME -> "game-$id"
        MediaKind.SERIES -> "episode-$id"
        MediaKind.MUSIC -> "song-$id"
    }
}

// Only logged experiences have a place in the timeline. Status flags and prior totals are not events.
private fun MediaLibrary.eventDays() = combine(
    movies.entries, games.games, series.entries, music.songs,
) { films, games, shows, songs ->
    buildList {
        for (film in films) for (watch in film.watches) {
            val hit = MediaHit(MediaKind.MOVIE, film.id, film.title, watch.note)
            add(ActivityEntry(watch.id, watch.date, hit))
        }
        for (game in games) for (session in game.sessions) {
            val detail = listOf(game.details.platform, session.note).filter { it.isNotBlank() }.joinToString(" · ")
            val hit = MediaHit(MediaKind.GAME, game.id, game.details.title, detail)
            add(ActivityEntry(session.id, session.date, hit, session.minutes))
        }
        for (show in shows) for (season in show.seasons) for (episode in season.episodes) {
            for (watch in episode.watches) {
                val detail = listOf("S${season.number}E${episode.number}", watch.note).filter { it.isNotBlank() }
                val hit = MediaHit(MediaKind.SERIES, show.id, show.details.title, detail.joinToString(" · "))
                add(ActivityEntry(watch.id, watch.date, hit))
            }
        }
        for (song in songs) for (listen in song.listens) {
            val detail = listOf(song.details.artist, listen.note).filter { it.isNotBlank() }.joinToString(" · ")
            val hit = MediaHit(MediaKind.MUSIC, song.id, song.details.title, detail)
            add(ActivityEntry(listen.id, listen.date, hit))
        }
    }.groupBy { it.date }.entries.sortedByDescending { it.key }
}.flowOn(Dispatchers.Default)

@Composable
internal fun ActivityTimeline(
    library: MediaLibrary,
    period: ActivityPeriod,
    onPeriodChange: (ActivityPeriod) -> Unit,
    back: () -> Unit,
    open: (MediaHit) -> Unit,
) {
    val days = remember(library) { library.eventDays() }
    val gutter = if (LocalShellCompact.current) 16.dp else 24.dp
    val manager = library.management
    val scope = rememberCoroutineScope()
    var removed by rememberSaveable { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<ActivityEntry?>(null) }
    var undo by remember { mutableStateOf<ActivityEntry?>(null) }
    var restored by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    fun change(ref: MediaRef, id: String, removing: ActivityEntry? = null) {
        if (busy) return
        busy = true
        failed = false
        restored = false
        scope.launch {
            try {
                if (removing != null) manager.trashEvent(ref, id) else manager.restoreEvent(ref, id)
                undo = removing
                restored = removing == null
                confirm = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            } finally {
                busy = false
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(end = gutter), verticalAlignment = Alignment.CenterVertically) {
            SectionTitle(stringResource(Res.string.shell_records), back, Modifier.weight(1f).padding(vertical = 6.dp))
            FilterChip(removed, { removed = !removed; restored = false; failed = false },
                label = { Text(stringResource(Res.string.manage_removed)) },
                modifier = Modifier.testTag("removedActivity"), enabled = !busy)
        }
        HorizontalDivider()
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (failed && confirm == null) Text(stringResource(Res.string.manage_failed),
            Modifier.padding(gutter).semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
        val last = undo
        if (last != null || restored) {
            Row(Modifier.fillMaxWidth().padding(horizontal = gutter), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(if (last == null) Res.string.manage_event_restored else Res.string.manage_event_removed),
                    Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.labelLarge)
                if (last != null) TextButton({ change(last.ref, last.id) },
                    Modifier.testTag("undoActivity"), enabled = !busy) { Text(stringResource(Res.string.manage_undo)) }
                ShellButton(Glyph.Close, stringResource(Res.string.shell_clear), "dismissActivityNotice") {
                    restored = false
                    undo = null
                }
            }
        }
        if (removed) {
            RecordFeed(remember(manager) { manager.trashedEvents }) { entries ->
                LazyColumn(Modifier.fillMaxSize().testTag("removedRows"), contentPadding = PaddingValues(horizontal = gutter)) {
                    item {
                        Text(stringResource(Res.string.manage_event_hidden), Modifier.padding(vertical = 12.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                    if (entries.isEmpty()) item { Text(stringResource(Res.string.manage_empty_trash)) }
                    items(entries, key = { it.ref.kind.name + ":" + it.eventId }) { row ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(row.title, style = MaterialTheme.typography.titleMedium)
                                val summary = listOfNotNull(
                                    row.ref.kind.label(), row.date?.toString() ?: stringResource(Res.string.unknown_date),
                                    row.minutes?.let { stringResource(Res.string.shell_play_time, it) },
                                    if (row.season != null && row.episode != null) "S${row.season}E${row.episode}" else null,
                                    row.note.takeIf { it.isNotBlank() },
                                )
                                Text(summary.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            OutlinedButton({ change(row.ref, row.eventId) },
                                Modifier.testTag("restoreActivity-" + row.eventId), enabled = !busy, shape = PanelShape) {
                                Text(stringResource(Res.string.manage_restore))
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        } else RecordFeed(days) { groups ->
            if (groups.isEmpty()) {
                Text(stringResource(Res.string.shell_no_events), Modifier.padding(gutter),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                val summary = remember(groups, period) { activitySummary(groups, period) }
                LazyColumn(Modifier.fillMaxSize().testTag("activityRows"), contentPadding = PaddingValues(horizontal = gutter)) {
                    item(key = "overview") { ActivityOverview(summary, period, onPeriodChange) }
                    if (summary.days.isEmpty()) item {
                        Text(stringResource(Res.string.stats_none), Modifier.padding(vertical = gutter),
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    summary.days.forEach { (date, events) ->
                        item(key = "day-$date", contentType = "date") {
                            Text(date?.toString() ?: stringResource(Res.string.unknown_date),
                                Modifier.padding(top = 18.dp, bottom = 8.dp).semantics { heading() },
                                style = MaterialTheme.typography.titleMedium)
                            HorizontalDivider()
                        }
                        items(events, key = { it.key }, contentType = { "event" }) { event ->
                            val hit = if (event.minutes == null) event.hit else {
                                val duration = stringResource(Res.string.shell_play_time, event.minutes)
                                event.hit.copy(subtitle = listOf(event.hit.subtitle, duration)
                                    .filter { it.isNotBlank() }.joinToString(" · "))
                            }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.weight(1f)) { MediaResult(hit, "activity-${event.key}", open) }
                                val label = stringResource(Res.string.manage_event_remove) + " · " + hit.title
                                IconButton({ failed = false; confirm = event.copy(hit = hit) },
                                    Modifier.testTag("removeActivity-" + event.id).semantics { contentDescription = label },
                                    enabled = !busy) { StitchIcon(Glyph.Trash, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                        }
                    }
                }
            }
        }
    }
    confirm?.let { event ->
        fun cancel() { if (!busy) { confirm = null; failed = false } }
        AlertDialog(
            onDismissRequest = ::cancel,
            title = { Text(stringResource(Res.string.manage_event_remove)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(event.hit.title, style = MaterialTheme.typography.titleMedium, maxLines = 2)
                    Text(listOf(event.hit.kind.label(), event.date?.toString() ?: stringResource(Res.string.unknown_date),
                        event.hit.subtitle).filter { it.isNotBlank() }.joinToString(" · "), maxLines = 4)
                    Text(stringResource(Res.string.manage_event_notice))
                    if (failed) Text(stringResource(Res.string.manage_failed), color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = {
                Button({ change(event.ref, event.id, event) }, Modifier.testTag("confirmActivityRemoval"),
                    enabled = !busy, shape = PanelShape) { Text(stringResource(Res.string.manage_move)) }
            },
            dismissButton = {
                TextButton(::cancel, Modifier.testTag("cancelActivityRemoval"), enabled = !busy) {
                    Text(stringResource(Res.string.cancel_label))
                }
            },
        )
    }
}
