package app.momently

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.flow.catch
import app.momently.media.SeriesDraft
import app.momently.media.SeriesEntry
import app.momently.media.SeriesLibrary
import app.momently.media.SeriesSeason
import app.momently.media.Watch
import app.momently.media.WatchDraft
import app.momently.media.isValidEventDate
import app.momently.media.MediaKind
import app.momently.resources.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock

@Composable
internal fun SeriesShelf(library: SeriesLibrary, request: OpenEntry?) {
    var adding by rememberSaveable { mutableStateOf(false) }
    RecordShelf(
        kind = MediaKind.SERIES,
        request = request,
        records = library.entries,
        id = { it.id },
        title = { it.details.title },
        activity = { entry ->
            entry.seasons.asSequence().flatMap { it.episodes }.flatMap { it.watches }.mapNotNull { it.date }.maxOrNull()
        },
        caption = { entry, date ->
            val count = entry.savedCount
            val label = when {
                entry.expectedCount != null -> stringResource(Res.string.season_progress, entry.watchedCount, entry.expectedCount.toString())
                count == 0 -> stringResource(Res.string.series_count, entry.watchedCount)
                else -> stringResource(Res.string.shelves_episode_progress, entry.watchedCount, count)
            }
            // Only a dated premiere can supply the year. Imported later seasons can be incomplete.
            val premiere = entry.seasons.firstOrNull { it.number == 1 }?.episodes
                ?.firstOrNull { it.number == 1 }?.airedOn
            ShelfCaption(label, entry.details.rating, entry.details.favorite, date,
                entry.expectedCount?.let { entry.watchedCount.toFloat() / it }, year = premiere?.year)
        },
        rating = { it.details.rating },
        metricLabel = stringResource(Res.string.shelf_episode_count), metric = { it.watchedCount.toLong() },
        filters = listOf(
            ShelfFilter<SeriesEntry>(stringResource(Res.string.shelves_watching)) { entry ->
                entry.seasons.any { it.number > 0 && (it.episodes.any { ep -> ep.progressMinutes > 0 } ||
                    entry.watchedCount > 0 && (it.nextUnwatched != null || it.usableEstimate == null)) }
            },
            ShelfFilter<SeriesEntry>(stringResource(Res.string.shelves_caught_up)) { entry ->
                entry.watchedCount > 0 && entry.watchedCount.toLong() == entry.expectedCount &&
                    entry.seasons.none { it.number > 0 && it.episodes.any { ep -> ep.progressMinutes > 0 } }
            },
            ShelfFilter<SeriesEntry>(stringResource(Res.string.shelves_rated), ShelfFacet.Rating) { it.details.rating != null },
            ShelfFilter<SeriesEntry>(stringResource(Res.string.filter_favorites), ShelfFacet.Favorite) { it.details.favorite },
            ShelfFilter<SeriesEntry>(stringResource(Res.string.shelf_unrated), ShelfFacet.Rating) { it.details.rating == null },
            ShelfFilter<SeriesEntry>(stringResource(Res.string.shelf_not_started)) { entry ->
                entry.watchedCount == 0 && entry.seasons.none { season ->
                    season.number > 0 && season.episodes.any { it.progressMinutes > 0 }
                }
            },
        ),
        matches = { series, search ->
            series.details.title.contains(search, ignoreCase = true) ||
                series.details.note.contains(search, ignoreCase = true) ||
                series.seasons.any { season ->
                    season.episodes.any { episode ->
                        episode.title.contains(search, true) || episode.watches.any { it.note.contains(search, true) }
                    }
                }
        },
        addLabel = stringResource(Res.string.series_add),
        onAdd = { adding = true },
        addDialog = { entries, created ->
            if (adding) UnifiedAdd(MediaKind.SERIES, Res.string.series_add, { adding = false }, created,
                local = { term ->
                    entries.filter { it.details.title.contains(term, true) }.map {
                        AddMatch(it.id, it.details.title, it.watchedCount.toString() + " / " + (it.expectedCount?.toString() ?: "–"))
                    }
                }) { saved, close -> SeriesEditor(library, null, entries, saved, dismiss = close) }
        },
        fullDetails = if (LocalShellCompact.current) null else { entry, _, close, _ ->
            DesktopSeriesDetail(entry, library, close)
        },
        detailFooter = { entry -> NextEpisode(entry, library) },
        details = { entry, _, _ -> SeriesDetails(entry, library) },
    )
}

@Composable
private fun NextEpisode(entry: SeriesEntry, library: SeriesLibrary) {
    val upcoming = entry.seasons.firstNotNullOfOrNull { section ->
        if (section.number == 0) null else section.nextUnwatched?.let { section.number to it }
    }
    // Freeze the exact target while the editor is open, even if an import changes the next gap.
    var season by rememberSaveable { mutableIntStateOf(0) }
    var episode by rememberSaveable { mutableIntStateOf(0) }
    if (upcoming != null) {
        HorizontalDivider()
        StitchButton({
            season = upcoming.first
            episode = upcoming.second
        }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)
            .heightIn(min = 48.dp).testTag("seriesNext"), shape = PanelShape) {
            StitchIcon(Glyph.Check, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(Res.string.series_next, upcoming.first, upcoming.second))
        }
    }
    if (episode != 0) EpisodeEditor(library, entry, season, episode) { episode = 0 }
}

internal fun SeriesEntry.displaySeason(selected: Int?): SeriesSeason? {
    seasons.firstOrNull { it.number == selected }?.let { return it }
    return seasons.firstOrNull { season -> season.number > 0 && season.episodes.any { it.progressMinutes > 0 } }
        ?: seasons.firstOrNull { it.number > 0 && it.nextUnwatched != null }
        ?: seasons.lastOrNull { it.number > 0 } ?: seasons.firstOrNull()
}

internal fun suggestedEpisode(show: SeriesEntry, selectedSeason: Int? = null): Pair<Int, Int> {
    val group = show.displaySeason(selectedSeason) ?: return 1 to 1
    val resume = group.episodes.firstOrNull { it.progressMinutes > 0 }
    val last = group.episodes.lastOrNull()?.number ?: 0
    val episode = resume?.number ?: group.nextUnwatched ?: if (last == Int.MAX_VALUE) last else last + 1
    return group.number to episode
}

@Composable
internal fun episodeProgressLabel(minutes: Int): String =
    stringResource(Res.string.series_resume, mediaDuration(minutes.toLong(), DurationStyle.Exact))

private data class EpisodeViewing(val season: Int, val episode: Int, val watch: Watch)

@Composable
private fun EpisodeHistory(
    viewings: List<EpisodeViewing>, edit: (String) -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(true) }
    ExperienceHistory(MediaKind.SERIES, viewings.size, "seriesHistory", expanded) { expanded = !expanded }
    if (!expanded || viewings.isEmpty()) return
    var limit by rememberSaveable { mutableIntStateOf(3) }
    ShelfRows {
        viewings.take(limit).forEachIndexed { index, (season, episode, watch) ->
            key(watch.id) {
                if (index > 0) HorizontalDivider()
                val label = if (season == 0) stringResource(Res.string.series_special_label, episode)
                    else stringResource(Res.string.series_label, season, episode)
                val date = watch.date?.toString() ?: stringResource(Res.string.unknown_date)
                val action = label + " · " + stringResource(Res.string.series_edit_watch_action, date)
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp).testTag("episodeWatch-" + watch.id)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(date, style = MaterialTheme.typography.labelLarge)
                            Text(label, style = MaterialTheme.typography.bodySmall)
                        }
                        StitchTextButton({ edit(watch.id) }, Modifier.heightIn(min = 48.dp)
                            .testTag("episodeWatchEdit").semantics { contentDescription = action }) {
                            Text(stringResource(Res.string.log_update))
                        }
                    }
                    if (watch.note.isNotBlank()) Text(watch.note, Modifier.padding(bottom = 8.dp),
                        style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        if (limit < viewings.size) StitchTextButton({ limit += 20 }, Modifier.testTag("seriesMoreHistory")) {
            Text(stringResource(Res.string.record_more))
        }
    }
}

@Composable
internal fun SeriesDetails(entry: SeriesEntry, library: SeriesLibrary, selection: MutableState<Int?>? = null) {
    val desktop = selection != null
    var editing by rememberSaveable { mutableStateOf(false) }
    var correctingId by rememberSaveable { mutableStateOf<String?>(null) }
    var recording by rememberSaveable { mutableStateOf(false) }
    var seasonDetails by rememberSaveable { mutableStateOf(false) }
    var episodeDetails by rememberSaveable { mutableStateOf(false) }
    var creatingEpisode by rememberSaveable { mutableStateOf(false) }
    var season by rememberSaveable { mutableIntStateOf(1) }
    var episode by rememberSaveable { mutableIntStateOf(1) }
    var openSeason by (selection ?: rememberSaveable { mutableStateOf<Int?>(null) })
    var managing by remember { mutableStateOf(false) }
    var marksSaved by remember { mutableStateOf(false) }
    val group = entry.displaySeason(openSeason)
    val details = entry.details
    val mappingStore = library.mappings
    var mappingError by remember(entry.id) { mutableStateOf(false) }
    val links = if (mappingStore == null) emptyList() else remember(mappingStore, entry.id) {
        mappingStore.observe(entry.id).catch { mappingError = true; emit(emptyList()) }
    }.collectAsState(emptyList()).value
    val byEpisode = remember(links) {
        links.flatMap { link -> link.localEpisodeIds.map { it to link.candidate } }
            .groupBy({ it.first }, { it.second })
    }
    val viewings = remember(entry.seasons, desktop) {
        if (desktop) return@remember emptyList()
        entry.seasons.flatMap { section ->
            section.episodes.flatMap { item -> item.watches.map { EpisodeViewing(section.number, item.number, it) } }
        }.sortedByDescending { it.watch.date }
    }
    val currentProgress: @Composable () -> Unit = {
        group?.episodes?.firstOrNull { it.progressMinutes > 0 }?.let { paused ->
            val name = if (group.number == 0) stringResource(Res.string.series_special_label, paused.number)
                else stringResource(Res.string.series_label, group.number, paused.number)
            Text(name + " · " + episodeProgressLabel(paused.progressMinutes),
                Modifier.testTag("seriesCurrentProgress"), style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (!desktop) currentProgress()
    val log = {
        val target = suggestedEpisode(entry, openSeason)
        season = target.first
        episode = target.second
        recording = true
    }
    if (!desktop) {
        ExperienceCard(MediaKind.SERIES, viewings.size, viewings.firstOrNull()?.watch?.date, "seriesLog", log)
        EpisodeHistory(viewings) { correctingId = it }
    }
    correctingId?.let { id ->
        viewings.firstOrNull { it.watch.id == id }?.let { (section, number, watch) ->
            key(id) { EpisodeEditor(library, entry, section, number, watch) { correctingId = null } }
        }
    }
    if (mappingError) Text(stringResource(Res.string.emap_error), color = MaterialTheme.colorScheme.error)
    val tools: @Composable () -> Unit = {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (desktop) StitchTextButton(log, Modifier.testTag("seriesLog")) { Text(stringResource(Res.string.series_log)) }
            else StitchTextButton({ editing = true }, Modifier.testTag("seriesEdit")) { Text(stringResource(Res.string.series_edit)) }
            StitchTextButton({ managing = true; marksSaved = false }, Modifier.testTag("seriesBatch")) {
                Text(stringResource(Res.string.series_batch))
            }
            StitchTextButton({
                season = group?.number ?: 1
                seasonDetails = true
            }, Modifier.testTag("seasonDetails")) { Text(stringResource(Res.string.season_details)) }
            StitchTextButton({
                season = group?.number ?: 1
                val existing = group?.episodes.orEmpty()
                episode = (existing.indices.firstOrNull { existing[it].number != it + 1 } ?: existing.size) + 1
                creatingEpisode = true
                episodeDetails = true
            }, Modifier.testTag("episodeNew")) { Text(stringResource(Res.string.episode_new)) }
            TvMazeEpisodeAction(entry, library) { openSeason = it }
            if (mappingStore != null && !mappingError && entry.seasons.any { it.episodes.isNotEmpty() }) {
                MappingButton(entry, mappingStore, group?.number ?: 1, links)
            }
        }
    }
    if (!desktop) tools()
    if (seasonDetails) SeasonInfoDialog(library, entry, season, { seasonDetails = false }) { openSeason = it }
    if (episodeDetails) EpisodeInfoDialog(library, entry, season, episode, creatingEpisode,
        { episodeDetails = false }) { openSeason = it }
    if (marksSaved) Text(stringResource(Res.string.series_mark_saved), style = MaterialTheme.typography.bodySmall)
    if (managing) {
        SeriesBatchDialog(entry, group?.number ?: 1, library, { managing = false }) {
            openSeason = it
            marksSaved = true
        }
    }
    if (entry.seasons.isEmpty()) Text(stringResource(Res.string.series_empty))
    if (group != null) {
        val watched = group.episodes.count { it.watched }
        val fraction = group.usableEstimate?.let { watched.toFloat() / it }
        val tabs = rememberLazyListState()
        LaunchedEffect(group.number) {
            tabs.scrollToItem(entry.seasons.indexOfFirst { it.number == group.number }.coerceAtLeast(0))
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.weight(1f, fill = desktop)) {
                    LazyRow(
                        Modifier.background(MaterialTheme.colorScheme.surfaceContainerLow, PanelShape).padding(2.dp),
                        state = tabs,
                    ) {
                        items(entry.seasons, key = { it.number }) { option ->
                            val selected = option.number == group.number
                            val count = option.episodes.count { it.watched }
                            val name = if (option.number == 0) stringResource(Res.string.series_specials)
                                else stringResource(Res.string.shelves_season, option.number)
                            Surface(
                                selected = selected, onClick = { openSeason = option.number },
                                modifier = Modifier.testTag("season-" + option.number)
                                    .then(if (desktop && layoutFontScale <= 1f) Modifier.height(24.dp)
                                        else Modifier.heightIn(min = 44.dp)),
                                shape = RoundedCornerShape(8.dp),
                                color = if (selected) MaterialTheme.colorScheme.surfaceContainerLowest
                                    else MaterialTheme.colorScheme.surfaceContainerLow,
                                contentColor = if (selected) MaterialTheme.colorScheme.onSurface
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                shadowElevation = if (selected) 1.dp else 0.dp,
                            ) {
                                Box(Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                                    Text("$name ($count/${option.usableEstimate ?: "?"})", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
                if (fraction != null) {
                    val percent = (fraction * 100).toInt().toString() + "%"
                    val progress = if (desktop && group.number > 0)
                        stringResource(Res.string.series_detail_progress, group.number, percent) else percent
                    Text(progress, style = MaterialTheme.typography.labelMedium,
                        fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (fraction != null) ShelfProgress(fraction)
            if (mappingStore != null) {
                group.episodes.asSequence().flatMap { byEpisode[it.id].orEmpty() }
                    .distinctBy { it.seasonFacts }.toList().forEach { candidate ->
                        MappingFacts(mappingStore, candidate, season = true)
                    }
            }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp),
                itemVerticalAlignment = Alignment.CenterVertically) {
                Text(group.expectedEpisodes?.let {
                    stringResource(Res.string.season_summary, watched, group.episodes.size, it)
                } ?: stringResource(Res.string.season_unknown, watched, group.episodes.size),
                    Modifier.testTag("seasonSummary"), style = MaterialTheme.typography.bodySmall)
                if (desktop) currentProgress()
            }
            if (group.expectedEpisodes != null && fraction == null) {
                Text(stringResource(Res.string.season_outdated), color = MaterialTheme.colorScheme.error)
            }
        }
        var limit by rememberSaveable(group.number) { mutableIntStateOf(20) }
        if (group.episodes.isNotEmpty()) ShelfRows {
            group.episodes.take(limit).forEachIndexed { index, item ->
                if (index > 0) HorizontalDivider()
                val label = if (group.number == 0) stringResource(Res.string.series_special_label, item.number)
                else stringResource(Res.string.series_label, group.number, item.number)
                if (desktop) {
                    DesktopSeriesEpisode(group.number, item, record = {
                        season = group.number
                        episode = item.number
                        recording = true
                    }, edit = {
                        season = group.number
                        episode = item.number
                        creatingEpisode = false
                        episodeDetails = true
                    })
                } else {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        StitchTextButton({
                            season = group.number
                            episode = item.number
                            recording = true
                        }, Modifier.weight(1f).heightIn(min = 48.dp).testTag("seriesRecord-${group.number}-${item.number}")) {
                            StitchIcon(if (item.watched) Glyph.Check else Glyph.Play, Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(label, style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace)
                                if (item.title.isNotEmpty()) Text(item.title, style = MaterialTheme.typography.bodyMedium)
                                if (item.watched) Text(stringResource(Res.string.rewatch), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        if (!item.watched && item.progressMinutes == 0) {
                            Text(stringResource(Res.string.series_unplayed), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        val edit = stringResource(Res.string.episode_edit_label, label)
                        StitchIconButton({
                            season = group.number
                            episode = item.number
                            creatingEpisode = false
                            episodeDetails = true
                        }, Modifier.testTag("episodeDetails-${group.number}-${item.number}").semantics { contentDescription = edit }) {
                            StitchIcon(Glyph.Edit, Modifier.size(16.dp))
                        }
                    }
                    item.airedOn?.let { Text(stringResource(Res.string.episode_aired, it.toString()),
                        Modifier.padding(horizontal = 12.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                item.origin?.let { TvMazeEpisodeCredit(it) }
                if (mappingStore != null) byEpisode[item.id].orEmpty().forEach { MappingFacts(mappingStore, it) }
                if (!desktop && item.progressMinutes > 0) Text(episodeProgressLabel(item.progressMinutes),
                    Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                if (item.seenWithoutHistory && item.watches.isEmpty()) {
                    key(item.id) { ImportedMark(label) { library.clearSeenFlag(item.id) } }
                }
            }
        }
        if (limit < group.episodes.size) {
            StitchTextButton({ limit += 20 }, Modifier.testTag("moreEpisodes")) { Text(stringResource(Res.string.series_more)) }
        }
    }
    if (desktop) tools()
    if (editing) SeriesEditor(library, entry) { editing = false }
    if (!desktop && details.note.isNotBlank()) {
        Text(stringResource(Res.string.series_note), style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(details.note, style = MaterialTheme.typography.bodyMedium)
    }
    if (recording) EpisodeEditor(library, entry, season, episode) { recording = false }
}

@Composable
private fun ImportedMark(label: String, clear: suspend () -> Unit) {
    var confirming by remember { mutableStateOf(false) }
    Text(stringResource(Res.string.seen_no_history))
    StitchTextButton({ confirming = true }, Modifier.testTag("clearEpisodeMark")) {
        Text(stringResource(Res.string.series_clear_mark))
    }
    if (confirming) {
        EntryDialog(
            title = stringResource(Res.string.series_clear_mark),
            dirty = false,
            valid = true,
            onDismiss = { confirming = false },
            onSave = clear,
        ) {
            Text(label)
            Text(stringResource(Res.string.series_mark_help))
        }
    }
}

@Composable
internal fun SeriesEditor(
    library: SeriesLibrary, entry: SeriesEntry?, known: List<SeriesEntry> = emptyList(),
    created: (String) -> Unit = {}, dismiss: () -> Unit,
) {
    val add = LocalAddDraft.current
    val source = rememberDraftSource(add?.source)
    val original = entry?.details ?: SeriesDraft(add?.title.orEmpty())
    val initialRating = original.rating?.let(::ratingText).orEmpty()
    var name by rememberSaveable { mutableStateOf(original.title) }
    var rating by rememberSaveable { mutableStateOf(initialRating) }
    var favorite by rememberSaveable { mutableStateOf(original.favorite) }
    var note by rememberSaveable { mutableStateOf(original.note) }
    val draft = SeriesDraft(name, parseRating(rating.trim()), favorite, note)
    EntryDialog(
        title = stringResource(if (entry == null) Res.string.series_add else Res.string.series_edit),
        dirty = original != draft || rating != initialRating || source.value != add?.source,
        valid = name.isNotBlank() && (rating.isBlank() || draft.rating != null),
        onDismiss = dismiss,
        findDuplicate = { duplicateSeries(known, name) },
        onSave = {
            if (entry == null) created(library.addSeries(draft, source.value))
            else library.editSeries(entry.id, draft)
        },
    ) {
        if (entry == null && add?.source == null) DraftSource(MediaKind.SERIES, name, source) { name = it }
        if (EditCandidateDetails() || name.isBlank()) StitchTextField(name, { name = it }, Modifier.fillMaxWidth().testTag("seriesTitle"),
            label = { Text(stringResource(Res.string.series_name)) }, singleLine = true)
        RatingField(rating) { rating = it }
        FavoriteField(favorite) { favorite = it }
        StitchTextField(note, { note = it }, Modifier.fillMaxWidth(),
            label = { Text(stringResource(Res.string.series_note)) }, maxLines = 5)
    }
}

@Composable
internal fun EpisodeEditor(
    library: SeriesLibrary,
    entry: SeriesEntry,
    initialSeason: Int,
    initialEpisode: Int,
    original: Watch? = null,
    dismiss: () -> Unit,
) {
    val today = Clock.System.todayIn(TimeZone.currentSystemDefault())
    var season by rememberSaveable { mutableStateOf(initialSeason.toString()) }
    var episode by rememberSaveable { mutableStateOf(initialEpisode.toString()) }
    var complete by rememberSaveable { mutableStateOf(true) }
    val initialDate = (original?.date ?: today).toString()
    val initialUnknown = original != null && original.date == null
    var dateText by rememberSaveable { mutableStateOf(initialDate) }
    var unknown by rememberSaveable { mutableStateOf(initialUnknown) }
    var note by rememberSaveable { mutableStateOf(original?.note.orEmpty()) }
    val seasonNo = season.toIntOrNull() ?: -1
    val episodeNo = episode.toIntOrNull() ?: -1
    val current = entry.seasons.firstOrNull { it.number == seasonNo }?.episodes?.firstOrNull { it.number == episodeNo }
    val start = current?.progressMinutes?.takeIf { it > 0 }?.toString().orEmpty()
    var minutes by rememberSaveable(seasonNo, episodeNo) { mutableStateOf(start) }
    val position = minutes.toIntOrNull() ?: -1
    val date = if (unknown) null else runCatching { LocalDate.parse(dateText.trim()) }.getOrNull()
    val validDate = unknown || (date != null && isValidEventDate(date, today))
    val validEpisode = seasonNo >= 0 && episodeNo >= 1
    EntryDialog(
        title = stringResource(if (original == null) Res.string.record_watch else Res.string.series_edit_watch),
        dirty = seasonNo != initialSeason || episodeNo != initialEpisode || !complete ||
            unknown != initialUnknown || dateText != initialDate || note != original?.note.orEmpty() || minutes != start,
        valid = validEpisode && (if (complete) validDate else position >= 0),
        onDismiss = dismiss,
        onSave = {
            when {
                original != null -> library.editEpisodeWatch(original.id, WatchDraft(date, note.trim()))
                complete -> library.recordEpisode(entry.id, seasonNo, episodeNo, WatchDraft(date, note.trim()))
                else -> library.saveProgress(entry.id, seasonNo, episodeNo, position)
            }
        },
    ) {
        Text(entry.details.title)
        if (current != null && current.title.isNotEmpty()) Text(current.title, style = MaterialTheme.typography.titleSmall)
        if (original != null) {
            Text(
                if (seasonNo == 0) stringResource(Res.string.series_special_label, episodeNo)
                else stringResource(Res.string.series_label, seasonNo, episodeNo),
            )
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                StitchTextField(season, { season = it }, Modifier.weight(1f).testTag("seriesSeason"),
                    label = { Text(stringResource(Res.string.series_season)) }, singleLine = true)
                StitchTextField(episode, { episode = it }, Modifier.weight(1f).testTag("seriesEpisode"),
                    label = { Text(stringResource(Res.string.series_number)) }, singleLine = true)
            }
            Text(stringResource(if (validEpisode) Res.string.series_special else Res.string.series_bad_number))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                StitchChoice(complete, { complete = true }, { Text(stringResource(Res.string.series_complete)) })
                StitchChoice(!complete, { complete = false }, { Text(stringResource(Res.string.series_progress)) },
                    Modifier.testTag("seriesProgress"))
            }
        }
        if (complete) {
            if (original == null && current?.watched == true) Text(stringResource(Res.string.series_again))
            if (original == null && current != null && !current.watched && current.progressMinutes > 0) {
                Text(stringResource(Res.string.series_progress_reset,
                    mediaDuration(current.progressMinutes.toLong(), DurationStyle.Exact)))
            }
            if (!unknown) {
                StitchTextField(dateText, { dateText = it }, Modifier.fillMaxWidth().testTag("seriesDate"),
                    label = { Text(stringResource(Res.string.watched_on)) }, singleLine = true, isError = !validDate)
                if (!validDate) Text(stringResource(Res.string.date_error), color = MaterialTheme.colorScheme.error)
            }
            StitchChoice(unknown, { unknown = !unknown }, { Text(stringResource(Res.string.unknown_date)) })
            StitchTextField(note, { note = it }, Modifier.fillMaxWidth().testTag("episodeWatchNote"),
                label = { Text(stringResource(Res.string.record_note)) }, maxLines = 5)
        } else {
            StitchTextField(minutes, { minutes = it }, Modifier.fillMaxWidth().testTag("seriesPosition"),
                label = { Text(stringResource(Res.string.series_position)) }, singleLine = true)
            if (position < 0) Text(stringResource(Res.string.series_bad_minutes))
        }
    }
}
