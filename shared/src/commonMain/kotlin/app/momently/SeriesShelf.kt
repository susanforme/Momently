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
                entry.expectedCount?.let { entry.watchedCount.toFloat() / it }, year = premiere?.year,
                posterLabel = entry.posterSeasonProgress())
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
        fullDetails = { entry, _, close, _ ->
            DesktopSeriesDetail(entry, library, close)
        },
        details = { _, _, _ -> },
    )
}

internal fun SeriesEntry.displaySeason(selected: Int?): SeriesSeason? {
    seasons.firstOrNull { it.number == selected }?.let { return it }
    return seasons.firstOrNull { season -> season.number > 0 && season.episodes.any { it.progressMinutes > 0 } }
        ?: seasons.firstOrNull { it.number > 0 && it.nextUnwatched != null }
        ?: seasons.lastOrNull { it.number > 0 } ?: seasons.firstOrNull()
}

internal fun SeriesEntry.posterSeasonProgress(): String? {
    val season = displaySeason(null)?.takeIf { it.number > 0 } ?: return null
    val total = season.usableEstimate
    if (total == null && season.episodes.isEmpty()) return null
    val watched = season.episodes.count { it.watched }
    return "S${season.number.toString().padStart(2, '0')} · $watched/${total ?: "–"}"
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

@Composable
internal fun SeriesDetails(entry: SeriesEntry, library: SeriesLibrary, selection: MutableState<Int?>) {
    val compact = LocalShellCompact.current
    var recording by rememberSaveable { mutableStateOf(false) }
    var seasonDetails by rememberSaveable { mutableStateOf(false) }
    var episodeDetails by rememberSaveable { mutableStateOf(false) }
    var creatingEpisode by rememberSaveable { mutableStateOf(false) }
    var season by rememberSaveable { mutableIntStateOf(1) }
    var episode by rememberSaveable { mutableIntStateOf(1) }
    var openSeason by selection
    var managing by remember { mutableStateOf(false) }
    var marksSaved by remember { mutableStateOf(false) }
    val group = entry.displaySeason(openSeason)
    val mappingStore = library.mappings
    var mappingError by remember(entry.id) { mutableStateOf(false) }
    val links = if (mappingStore == null) emptyList() else remember(mappingStore, entry.id) {
        mappingStore.observe(entry.id).catch { mappingError = true; emit(emptyList()) }
    }.collectAsState(emptyList()).value
    val byEpisode = remember(links) {
        links.flatMap { link -> link.localEpisodeIds.map { it to link.candidate } }
            .groupBy({ it.first }, { it.second })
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
    val log = {
        val target = suggestedEpisode(entry, openSeason)
        season = target.first
        episode = target.second
        recording = true
    }
    if (mappingError) Text(stringResource(Res.string.emap_error), color = MaterialTheme.colorScheme.error)
    val tools: @Composable () -> Unit = {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StitchTextButton(log, Modifier.testTag("seriesLog")) { Text(stringResource(Res.string.series_log)) }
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
                Box(Modifier.weight(1f)) {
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
                                    .then(if (!compact && layoutFontScale <= 1f) Modifier.height(24.dp)
                                        else Modifier.heightIn(min = 48.dp)),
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
                    val progress = if (!compact && group.number > 0)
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
                if (fraction == null || group.episodes.size != group.expectedEpisodes) Text(group.expectedEpisodes?.let {
                    stringResource(Res.string.season_summary, watched, group.episodes.size, it)
                } ?: stringResource(Res.string.season_unknown, watched, group.episodes.size),
                    Modifier.testTag("seasonSummary"), style = MaterialTheme.typography.bodySmall)
                currentProgress()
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
                item.origin?.let { TvMazeEpisodeCredit(it) }
                if (mappingStore != null) byEpisode[item.id].orEmpty().forEach { MappingFacts(mappingStore, it) }
                if (item.seenWithoutHistory && item.watches.isEmpty()) {
                    key(item.id) { ImportedMark(label) { library.clearSeenFlag(item.id) } }
                }
            }
        }
        if (limit < group.episodes.size) {
            StitchTextButton({ limit += 20 }, Modifier.testTag("moreEpisodes")) { Text(stringResource(Res.string.series_more)) }
        }
    }
    tools()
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
    val matching = duplicateContext(source.value, entry?.id, known.isEmpty())
    val candidates = if (entry == null) known else remember(library) { library.entries }.collectAsState(emptyList()).value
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
        valid = matching.ready && name.isNotBlank() && (rating.isBlank() || draft.rating != null),
        onDismiss = dismiss,
        findDuplicate = {
            if (entry != null && name == original.title) null else duplicateSeries(candidates, name, matching)
        },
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
