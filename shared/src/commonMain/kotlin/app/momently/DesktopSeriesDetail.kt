package app.momently

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import org.jetbrains.compose.resources.stringResource

private data class SeriesSource(val name: String, val mark: SourceMark, val title: String)
private data class Viewing(val season: Int, val episode: SeriesEpisode, val watch: Watch)

private fun episodeCode(season: Int, episode: Int) =
    "S" + season.toString().padStart(2, '0') + "E" + episode.toString().padStart(2, '0')

@Composable
internal fun DesktopSeriesDetail(entry: SeriesEntry, library: SeriesLibrary, close: () -> Unit) {
    val compact = LocalShellCompact.current
    val ref = MediaRef(MediaKind.SERIES, entry.id)
    val store = LocalSources.current.store
    val links by remember(store, ref) { store.links(ref).catch { emit(emptyList()) } }.collectAsState(emptyList())
    val source = links.firstOrNull { it.provider == ProviderId.TMDB } ?: links.firstOrNull()
    val facts = source?.screen
    val premiere = entry.seasons.find { it.number == 1 }?.episodes?.find { it.number == 1 }?.airedOn
    val viewings = remember(entry.seasons) {
        entry.seasons.flatMap { season ->
            season.episodes.flatMap { item -> item.watches.map { Viewing(season.number, item, it) } }
        }.sortedByDescending { it.watch.date }
    }
    val selection = rememberSaveable { mutableStateOf<Int?>(null) }
    val group = entry.displaySeason(selection.value)
    val next = entry.seasons.firstNotNullOfOrNull { season ->
        if (season.number == 0) null else season.nextUnwatched?.let { season.number to it }
    }
    val paused = entry.seasons.any { it.number != 0 && it.episodes.any { episode -> episode.progressMinutes > 0 } }
    val caughtUp = !paused && entry.watchedCount > 0 && entry.watchedCount.toLong() == entry.expectedCount
    val status = stringResource(when {
        caughtUp -> Res.string.shelves_caught_up
        paused || entry.watchedCount > 0 -> Res.string.shelves_watching
        else -> Res.string.shelf_not_started
    })
    val season = when (group?.number) {
        null -> "—"
        0 -> stringResource(Res.string.series_specials)
        else -> stringResource(Res.string.shelves_season, group.number)
    }
    val title = entry.details.title
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var targetSeason by rememberSaveable { mutableIntStateOf(1) }
    var targetEpisode by rememberSaveable { mutableIntStateOf(0) }
    val focus = remember { FocusRequester() }
    ShelfDetail(close, blocksRail = false)
    Surface(Modifier.fillMaxSize().testTag("seriesDetails").semantics { paneTitle = title },
        color = MaterialTheme.colorScheme.surfaceContainerLowest) {
        Column {
            DesktopDetailHeader(title, "entryBack", close, { editing = true }, "seriesEdit",
                stringResource(if (next == null) Res.string.series_log else Res.string.series_detail_next),
                "seriesNext", {
                    // Freeze the target at click time, even if a server import arrives during editing.
                    val target = next ?: suggestedEpisode(entry, selection.value)
                    targetSeason = target.first
                    targetEpisode = target.second
                }, kind = MediaKind.SERIES, backModifier = Modifier.focusRequester(focus))
            Column(Modifier.weight(1f).widthIn(max = 1024.dp).fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(if (compact) PaddingValues(16.dp, 16.dp, 16.dp, 96.dp) else PaddingValues(24.dp)),
                verticalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 16.dp)) {
                DesktopDetailHero(ref, title, status, entry.details.rating, facts?.date?.take(4)?.toIntOrNull() ?: premiere?.year,
                    facts?.original?.takeUnless { it == title },
                    listOfNotNull(facts?.creators?.takeIf(String::isNotBlank)?.let {
                        if (compact) stringResource(Res.string.tmdb_creators) + "  " + it else it
                    }, facts?.genres).filter(String::isNotBlank).joinToString(" · "),
                    source?.description, listOf(
                        DetailMetric(Glyph.Check, stringResource(Res.string.series_detail_total),
                            stringResource(Res.string.series_detail_count, entry.watchedCount, entry.expectedCount?.toString() ?: "—")),
                        DetailMetric(Glyph.Series, stringResource(Res.string.series_detail_current), season),
                        DetailMetric(Glyph.Calendar, stringResource(Res.string.series_detail_latest),
                            viewings.firstOrNull()?.watch?.date?.let { if (compact) CollectionDate(it) else it.toString() } ?: "—"),
                        DetailMetric(Glyph.Clock, stringResource(Res.string.series_detail_runtime),
                            facts?.minutes?.takeIf { it > 0 }?.let { mediaDuration(it.toLong(), DurationStyle.Exact) } ?: "—"),
                    ), modifier = Modifier.padding(bottom = if (compact) 4.dp else 8.dp))
                ScreenDetailTabs(listOf(
                    DetailTab(stringResource(Res.string.series_detail_episodes), Glyph.List, "seriesTabEpisodes"),
                    DetailTab(stringResource(Res.string.series_detail_history), Glyph.Clock, "seriesTabHistory"),
                    DetailTab(stringResource(Res.string.archive_personal), Glyph.Library, "seriesTabProfile"),
                ), tab) { tab = it }
                when (tab) {
                    0 -> SeriesDetails(entry, library, selection)
                    1 -> SeriesHistoryPage(entry, library, group?.number ?: 1, viewings, links)
                    else -> SeriesProfile(entry, viewings, status, caughtUp) { editing = true }
                }
                TmdbRecord(ref)
                if (tab == 2) CompositionLocalProvider(LocalMovieGallery provides true) {
                    EntryMetadata(MediaKind.SERIES, entry.id, title)
                }
            }
        }
    }
    if (!compact) LaunchedEffect(entry.id) { focus.requestFocus() }
    if (editing) SeriesEditor(library, entry) { editing = false }
    if (targetEpisode > 0) EpisodeEditor(library, entry, targetSeason, targetEpisode) { targetEpisode = 0 }
}

@Composable
internal fun DesktopSeriesEpisode(season: Int, item: SeriesEpisode, record: () -> Unit, edit: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val compact = LocalShellCompact.current
    val label = episodeCode(season, item.number)
    val latest = item.watches.mapNotNull { it.date }.maxOrNull()
    val action = stringResource(if (item.watched) Res.string.rewatch else Res.string.series_log)
    Row(Modifier.fillMaxWidth().padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).testTag("seriesRecord-$season-" + item.number)
            .clickable(onClickLabel = action, role = Role.Button, onClick = record)
            .padding(horizontal = 12.dp, vertical = if (compact) 8.dp else 12.dp).heightIn(min = 40.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp)) {
            // Opening the editor can add a rewatch, but cannot erase an existing observation.
            Box(Modifier.size(16.dp).background(if (item.watched) colors.primary else colors.surfaceContainerLowest, CircleShape)
                .border(1.dp, if (item.watched) colors.primary else colors.outline, CircleShape), contentAlignment = Alignment.Center) {
                if (item.watched) StitchIcon(Glyph.Check, Modifier.size(13.dp), colors.onPrimary)
            }
            Text(label, fontFamily = FontFamily.Monospace, style = if (compact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium,
                color = colors.onSurfaceVariant)
            Column(Modifier.weight(1f)) {
                Text(item.title.ifBlank { stringResource(Res.string.episode_link_untitled) },
                    style = if (compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium)
                item.airedOn?.let { Text(if (compact) it.toString() else stringResource(Res.string.episode_aired, it.toString()),
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant) }
            }
            Text(when {
                item.progressMinutes > 0 -> episodeProgressLabel(item.progressMinutes)
                latest != null -> CollectionDate(latest)
                item.watched -> stringResource(Res.string.series_complete)
                else -> stringResource(Res.string.series_unplayed)
            }, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        val editLabel = stringResource(Res.string.episode_edit_label, label)
        StitchIconButton(edit, Modifier.testTag("episodeDetails-$season-" + item.number)
            .semantics { contentDescription = editLabel }) { StitchIcon(Glyph.Edit, Modifier.size(16.dp)) }
    }
}

@Composable
private fun SeriesHistoryPage(
    entry: SeriesEntry, library: SeriesLibrary, season: Int, viewings: List<Viewing>, sources: List<MetadataCandidate>,
) {
    val mappings = library.mappings
    var failed by remember { mutableStateOf(false) }
    val links = if (mappings == null) emptyList() else remember(entry.id, mappings) {
        mappings.observe(entry.id).catch { failed = true; emit(emptyList()) }
    }.collectAsState(emptyList()).value
    val compact = LocalShellCompact.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(if (compact) Res.string.series_mobile_sources else Res.string.series_detail_sources), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        if (!failed && mappings != null && entry.seasons.any { it.episodes.isNotEmpty() })
            MappingButton(entry, mappings, season, links)
    }
    if (failed) Text(stringResource(Res.string.emap_error), color = MaterialTheme.colorScheme.error)
    SeriesSourceRows(entry.id, sources)
    var expanded by rememberSaveable { mutableStateOf(true) }
    var limit by rememberSaveable { mutableIntStateOf(20) }
    var correcting by rememberSaveable { mutableStateOf<String?>(null) }
    ExperienceHistory(MediaKind.SERIES, viewings.size, "seriesHistory", expanded) { expanded = !expanded }
    if (viewings.isEmpty()) Text(stringResource(Res.string.series_empty), style = MaterialTheme.typography.bodyMedium)
    else if (expanded) ShelfRows {
        viewings.take(limit).forEachIndexed { index, (number, item, watch) ->
            if (index > 0) HorizontalDivider()
            val code = episodeCode(number, item.number)
            val date = watch.date?.toString() ?: stringResource(Res.string.unknown_date)
            if (compact) {
                val caption = listOf(code, item.title, watch.note).filter(String::isNotBlank).joinToString(" · ")
                CompactWatch("episodeWatch-" + watch.id, "episodeWatchEdit", caption, date, null) { correcting = watch.id }
            } else Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).testTag("episodeWatch-" + watch.id),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(date, style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace)
                Text(code, style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.background(MaterialTheme.colorScheme.surfaceContainerLow, PanelShape).padding(6.dp))
                Column(Modifier.weight(1f)) {
                    if (item.title.isNotBlank()) Text(item.title, style = MaterialTheme.typography.bodyMedium)
                    if (watch.note.isNotBlank()) Text(watch.note, style = MaterialTheme.typography.bodySmall)
                }
                val edit = code + " · " + stringResource(Res.string.series_edit_watch_action, date)
                StitchIconButton({ correcting = watch.id }, Modifier.testTag("episodeWatchEdit")
                    .semantics { contentDescription = edit }) { StitchIcon(Glyph.Edit, Modifier.size(16.dp)) }
            }
        }
        if (viewings.size > limit) StitchTextButton({ limit += 20 }, Modifier.testTag("seriesMoreHistory")) {
            Text(stringResource(Res.string.record_more))
        }
    }
    viewings.find { it.watch.id == correcting }?.let { (number, item, watch) ->
        EpisodeEditor(library, entry, number, item.number, watch) { correcting = null }
    }
}

@Composable
private fun SeriesSourceRows(id: String, sources: List<MetadataCandidate>) {
    val store = LocalMovieSources.current
    var failed by remember { mutableStateOf(false) }
    val accounts = if (store == null) emptyList() else remember(store, id) {
        store.profiles.map { profiles ->
            profiles.flatMap { profile ->
                store.bindings(profile.id).filter { it.ref == MediaRef(MediaKind.SERIES, id) }
                    .map { SeriesSource(profile.name, profile.kind.mark, it.remoteTitle) }
            }
        }.catch { failed = true; emit(emptyList()) }
    }.collectAsState(emptyList()).value
    val rows = accounts + sources.map {
        SeriesSource(it.provider.label, if (it.provider == ProviderId.TMDB) SourceMark.Tmdb else SourceMark.Database, it.title)
    }.distinct()
    if (failed) Text(stringResource(Res.string.sources_failed), color = MaterialTheme.colorScheme.error)
    if (!failed && rows.isEmpty()) Text(stringResource(Res.string.series_source_empty),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (rows.isNotEmpty()) ShelfRows {
        rows.forEachIndexed { index, source ->
            if (index > 0) HorizontalDivider()
            if (LocalShellCompact.current) CompactSourceRow(source.name, source.mark, source.title)
            else Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SourceBadge(source.mark, compact = false)
                Text(source.name + " · " + source.title, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun SeriesProfile(entry: SeriesEntry, viewings: List<Viewing>, status: String, caughtUp: Boolean, edit: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val details = entry.details
    val regular = viewings.filter { it.season > 0 }.mapNotNull { it.watch.date }
    if (LocalShellCompact.current) {
        val editLabel = stringResource(Res.string.series_edit)
        CompactProfile(stringResource(Res.string.series_detail_profile),
            stringResource(Res.string.series_mobile_first) to (regular.lastOrNull()?.toString() ?: "—"),
            stringResource(Res.string.series_mobile_last) to
                (regular.firstOrNull()?.toString().takeIf { caughtUp } ?: status),
            details.note, "seriesPersonalNotes", "seriesEditNotes", edit) {
            CompactDetailSearch()
            StitchIconButton(edit, Modifier.testTag("seriesEdit").semantics { contentDescription = editLabel }) {
                StitchIcon(Glyph.Edit, Modifier.size(16.dp))
            }
        }
        return
    }
    Text(stringResource(Res.string.series_detail_profile), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(Res.string.series_detail_status), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            Text(status, Modifier.background(colors.primary, PanelShape).padding(horizontal = 12.dp, vertical = 6.dp),
                style = MaterialTheme.typography.labelMedium, color = colors.onPrimary)
        }
        Column(Modifier.weight(1f)) {
            Text(stringResource(Res.string.series_detail_rating), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (details.rating != null) StitchIcon(Glyph.Star, Modifier.size(18.dp), colors.secondary)
                Text(details.rating?.let { personalRatingScale.label(it) } ?: stringResource(Res.string.shelf_unrated),
                    Modifier.weight(1f).testTag("seriesPersonalRating"), style = MaterialTheme.typography.titleLarge)
                StitchOutlinedButton(edit, Modifier.testTag("seriesAdjustRating"), shape = PanelShape) {
                    Text(stringResource(Res.string.personal_game_adjust))
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        for ((label, date) in listOf(Res.string.series_detail_first to regular.lastOrNull(),
            Res.string.series_detail_last to regular.firstOrNull().takeIf { caughtUp })) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                Row(Modifier.fillMaxWidth().border(1.dp, colors.outlineVariant, PanelShape).padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(date?.toString() ?: "—", style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace)
                    StitchIcon(Glyph.Calendar, Modifier.size(16.dp))
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(Res.string.series_detail_notes), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
        StitchTextButton(edit, Modifier.testTag("seriesEditNotes")) {
            StitchIcon(Glyph.Edit, Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(stringResource(Res.string.personal_game_edit_notes))
        }
    }
    Text(details.note.ifBlank { "—" }, Modifier.fillMaxWidth().background(colors.surfaceContainerLow, PanelShape)
        .border(1.dp, colors.outlineVariant, PanelShape).padding(16.dp).testTag("seriesPersonalNotes"),
        style = MaterialTheme.typography.bodyMedium)
    HorizontalDivider()
}
