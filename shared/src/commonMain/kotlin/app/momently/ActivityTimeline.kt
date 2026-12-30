package app.momently

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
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
import kotlinx.coroutines.flow.flowOf
import kotlinx.datetime.LocalDate
import org.jetbrains.compose.resources.stringResource

internal data class ActivityEntry(val id: String, val date: LocalDate?, val hit: MediaHit, val minutes: Int? = null, val note: String = "",
    val work: MediaRef = MediaRef(hit.kind, hit.id),
    val edition: String? = null, val runtime: Int? = null,
    val platform: String? = null, val episodeId: String? = null, val album: Boolean = false, val external: Boolean = false,
) {
    val ref get() = MediaRef(hit.kind, hit.id)
    val key get() = when (hit.kind) {
        MediaKind.MOVIE -> "film-$id"
        MediaKind.GAME -> if (external) "platform-${hit.id}-$platform-$id" else "game-$id"
        MediaKind.SERIES -> "episode-$id"
        MediaKind.MUSIC -> if (album) "album-$id" else "song-$id"
    }
}

// Only logged experiences have a place in the timeline. Status flags and prior totals are not events.
internal fun MediaLibrary.eventDays() = combine(
    movies.entries, combine(games.games, games.relations,
        (games as? PlatformActivitySource)?.platformActivity ?: flowOf(emptyList()), ::gameLedger),
    series.entries, music.songs, music.albums,
) { films, gameData, shows, songs, albums ->
    val entries = buildList {
        addAll(gameData.entries)
        for (film in films) {
            val cuts = film.editions.associate { it.id to it.details }
            for (watch in film.watches) {
                val edition = watch.editionId?.let(cuts::get)
                val detail = listOfNotNull(film.year?.toString(), edition?.name).joinToString(" · ")
                val hit = MediaHit(MediaKind.MOVIE, film.id, film.title, detail, film.rating, film.favorite)
                add(ActivityEntry(watch.id, watch.date, hit, note = watch.note, edition = edition?.name, runtime = edition?.runtimeMinutes))
            }
        }
        for (show in shows) for (season in show.seasons) for (episode in season.episodes) {
            for (watch in episode.watches) {
                val detail = "S${season.number}E${episode.number}"
                val hit = MediaHit(MediaKind.SERIES, show.id, show.details.title, detail, show.details.rating, show.details.favorite)
                add(ActivityEntry(watch.id, watch.date, hit, note = watch.note, episodeId = episode.id))
            }
        }
        for (song in songs) for (listen in song.listens) {
            val detail = listOf(song.details.artist, song.details.album).filter { it.isNotBlank() }.joinToString(" · ")
            val hit = MediaHit(MediaKind.MUSIC, song.id, song.details.title, detail, song.details.rating, song.details.favorite)
            add(ActivityEntry(listen.id, listen.date, hit, note = listen.note))
        }
        for (album in albums) if (!album.trashed) for (listen in album.listens) {
            val caption = listOf(album.artist, album.edition).filter(String::isNotBlank).joinToString(" · ")
            val hit = MediaHit(MediaKind.MUSIC, "album:" + album.id, album.title, caption, album.rating, album.favorite)
            add(ActivityEntry(listen.id, listen.date, hit, note = listen.note, album = true))
        }
    }.groupBy { it.date }.entries.sortedByDescending { it.key }
    listOf(ActivityLedger(entries, gameData.baselines))
}.flowOn(Dispatchers.Default)

@Composable
internal fun ActivityTimeline(
    library: MediaLibrary,
    period: ActivityPeriod,
    onPeriodChange: (ActivityPeriod) -> Unit,
    back: () -> Unit,
    kind: MediaKind? = null,
    selectKind: (MediaKind?) -> Unit = {},
    initialFilter: ActivityFilter = ActivityFilter(),
    showStats: (() -> Unit)? = null,
    open: (MediaHit) -> Unit,
) {
    val days = remember(library) {
        library.eventDays().combine(library.enrichment.screenRuntimes) { ledgers, runtimes ->
            listOf(ledgers.single() to runtimes)
        }
    }
    val compact = LocalShellCompact.current
    var filter by remember(library, kind, initialFilter) { mutableStateOf(initialFilter) }
    var picking by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<LogTarget?>(null) }
    var stats by rememberSaveable { mutableStateOf(period != ActivityPeriod() || initialFilter != ActivityFilter()) }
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
        Row(Modifier.fillMaxWidth().padding(end = gutter, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            SectionTitle(stringResource(Res.string.shell_records), back, Modifier.weight(1f))
            CompactDetailSearch()
            if (!removed) {
                if (!compact && showStats != null) {
                    OutlinedButton(showStats, Modifier.testTag("activityDashboard"), shape = PanelShape) {
                        StitchIcon(Glyph.Stats, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(Res.string.overview_dashboard))
                    }
                }
                ShellButton(Glyph.Calendar, stringResource(Res.string.log_summary), "logStats") {
                    stats = !stats
                    if (!stats) { filter = ActivityFilter(); onPeriodChange(ActivityPeriod()) }
                }
            }
            IconToggleButton(removed, { removed = it; restored = false; failed = false },
                Modifier.testTag("removedActivity"), enabled = !busy) {
                val label = stringResource(Res.string.manage_removed)
                StitchIcon(Glyph.Trash, Modifier.size(18.dp).semantics { contentDescription = label },
                    if (removed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!removed) Button({ picking = true }, Modifier.testTag("logNew"), enabled = !busy,
                shape = PanelShape, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                StitchIcon(Glyph.Edit, Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text(stringResource(if (compact) Res.string.log_new else Res.string.log_desktop),
                    style = MaterialTheme.typography.labelMedium)
            }
        }
        if (!removed) Row(Modifier.fillMaxWidth().padding(horizontal = gutter).padding(bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (category in logCategories) SearchPill(category.label(), "logFilter-$category", kind == category, category.icon) {
                    selectKind(category.takeUnless { it == kind })
                }
            }
            if (!compact) Text(stringResource(Res.string.log_sort), color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelSmall)
        }
        HorizontalDivider()
        if (busy) BusyBar(Modifier.fillMaxWidth())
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
                    items(entries, key = { it.ref.kind.name + ":" + it.ref.id + ":" + it.eventId }) { row ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(row.title, style = MaterialTheme.typography.titleMedium)
                                val summary = listOfNotNull(
                                    row.ref.resultLabel(), row.date?.toString() ?: stringResource(Res.string.unknown_date),
                                    row.minutes?.let { mediaDuration(it.toLong(), DurationStyle.Exact) },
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
        } else RecordFeed(days) { snapshots ->
            val (ledger, runtimes) = snapshots.single()
            val (groups, baselines) = ledger
            if (groups.isEmpty() && baselines.isEmpty() && !stats) {
                Text(stringResource(Res.string.shell_no_events), Modifier.padding(gutter),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                val summary = remember(snapshots, period, kind, filter) {
                    val selected = if (kind == null) groups else groups.associate { (date, rows) ->
                        date to rows.filter { it.ref.kind == kind }
                    }.filterValues { it.isNotEmpty() }.entries.toList()
                    activitySummary(selected, period, filter,
                        if (kind == null || kind == MediaKind.GAME) baselines else emptyList(), runtimes)
                }
                key(kind) {
                    LazyColumn(Modifier.widthIn(max = 944.dp).fillMaxSize().testTag("activityRows"),
                        contentPadding = PaddingValues(start = gutter, end = gutter, bottom = gutter)) {
                        if (stats) item(key = "overview") { ActivityOverview(summary, period, onPeriodChange, filter) {
                            filter = it
                        } }
                        if (summary.days.isEmpty()) item {
                            Text(stringResource(Res.string.stats_none), Modifier.padding(vertical = gutter),
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        summary.days.forEach { (date, events) ->
                            item(key = "day-$date", contentType = "date") {
                                Row(Modifier.padding(top = 20.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Text(date?.let { CollectionDate(it) } ?: stringResource(Res.string.unknown_date),
                                        Modifier.testTag("logDay-$date").semantics { heading() }, style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
                                        color = if (compact) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                                    if (!compact) HorizontalDivider(Modifier.weight(1f))
                                }
                            }
                            itemsIndexed(events, key = { _, entry -> entry.key }, contentType = { _, _ -> "event" }) { index, event ->
                                LogRow(event, event.durationMinutes(runtimes), index == 0, index == events.lastIndex, busy, open,
                                    edit = { editing = LogTarget(event.ref, event.id) },
                                    remove = { failed = false; confirm = event })
                            }
                        }
                    }
                }
            }
            confirm?.let { event ->
                ConfirmActivityRemoval(event, event.durationMinutes(runtimes), busy, failed,
                    dismiss = { confirm = null; failed = false },
                    remove = { change(event.ref, event.id, event) })
            }
        }
    }
    if (picking) LogPicker(library, kind, { picking = false }) {
        editing = it
        picking = false
    }
    editing?.let { target -> ActivityEditor(library, target) { editing = null } }
}

@Composable
private fun ConfirmActivityRemoval(
    event: ActivityEntry, duration: Long?, busy: Boolean, failed: Boolean, dismiss: () -> Unit, remove: () -> Unit,
) {
    fun cancel() { if (!busy) dismiss() }
    AlertDialog(
        onDismissRequest = ::cancel,
        title = { Text(stringResource(Res.string.manage_event_remove)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(event.hit.title, style = MaterialTheme.typography.titleMedium, maxLines = 2)
                Text(listOf(event.ref.resultLabel(), event.date?.toString() ?: stringResource(Res.string.unknown_date),
                    event.hit.subtitle, duration?.let { mediaDuration(it, DurationStyle.Exact) }.orEmpty(), event.note)
                    .filter { it.isNotBlank() }.joinToString(" · "), maxLines = 4)
                Text(stringResource(Res.string.manage_event_notice))
                if (failed) Text(stringResource(Res.string.manage_failed), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            Button(remove, Modifier.testTag("confirmActivityRemoval"),
                enabled = !busy, shape = PanelShape) { Text(stringResource(Res.string.manage_move)) }
        },
        dismissButton = {
            TextButton(::cancel, Modifier.testTag("cancelActivityRemoval"), enabled = !busy) {
                Text(stringResource(Res.string.cancel_label))
            }
        },
    )
}

@Composable
private fun LogRow(
    event: ActivityEntry, duration: Long?, first: Boolean, last: Boolean, busy: Boolean,
    open: (MediaHit) -> Unit, edit: () -> Unit, remove: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val compact = LocalShellCompact.current
    val hit = event.hit
    val top = if (first) 12.dp else 0.dp
    val bottom = if (last) 12.dp else 0.dp
    val shape = RoundedCornerShape(top, top, bottom, bottom)
    val width = if (compact) 44.dp else 48.dp
    val height = if (hit.kind == MediaKind.MUSIC) width else if (compact) 64.dp else 72.dp
    Row(Modifier.fillMaxWidth().clip(shape).border(1.dp, colors.outlineVariant, shape)
        .background(colors.surfaceContainerLowest), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).testTag("activity-" + event.key).clickable(role = Role.Button) { open(hit) }
            .padding(start = 14.dp, top = 14.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val artwork = Modifier.size(width, height).clip(MaterialTheme.shapes.small)
            if (event.album) ArtworkFallback(MediaKind.MUSIC, hit.title, artwork)
            else MediaArtwork(event.ref, hit.title, artwork)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (!compact) Text(hit.kind.label(), Modifier.background(colors.surfaceContainerLow, MaterialTheme.shapes.small)
                        .padding(horizontal = 8.dp, vertical = 3.dp), style = MaterialTheme.typography.labelSmall)
                    Text(hit.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                val line = listOfNotNull(
                    hit.kind.label().takeIf { compact },
                    if (event.album) stringResource(Res.string.stats_album_event) else null,
                    if (event.external) stringResource(Res.string.stats_external) else null,
                    hit.subtitle.takeIf { it.isNotBlank() },
                    duration?.let { mediaDuration(it, DurationStyle.Exact) },
                    hit.rating?.let { stringResource(Res.string.my_rating) + " " + personalRatingScale.label(it, compact = true) },
                )
                if (line.isNotEmpty()) Text(line.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (event.note.isNotBlank()) Text(event.note,
                    Modifier.fillMaxWidth().background(colors.surfaceContainerLow, MaterialTheme.shapes.small).padding(8.dp),
                    style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
        val editLabel = stringResource(Res.string.log_update) + " · " + hit.title
        val removeLabel = stringResource(Res.string.manage_event_remove) + " · " + hit.title
        val actions = @Composable {
            IconButton(edit, Modifier.testTag("editActivity-" + event.id).semantics { contentDescription = editLabel },
                enabled = !busy) { StitchIcon(Glyph.Edit, Modifier.size(18.dp), colors.onSurfaceVariant) }
            IconButton(remove, Modifier.testTag("removeActivity-" + event.id).semantics { contentDescription = removeLabel },
                enabled = !busy) { StitchIcon(Glyph.Trash, Modifier.size(18.dp), colors.onSurfaceVariant) }
        }
        if (!event.external) { if (compact) Column { actions() } else Row { actions() } }
    }
}
