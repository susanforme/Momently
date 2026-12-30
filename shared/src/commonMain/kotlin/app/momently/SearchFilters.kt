package app.momently

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.momently.media.MediaKind
import app.momently.media.ProgressFilter
import app.momently.media.SearchFilter
import app.momently.media.SearchStatus
import app.momently.resources.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.datetime.LocalDate
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun SearchFilterBar(
    filter: SearchFilter,
    availableTags: Flow<List<String>>,
    onChange: (SearchFilter) -> Unit,
) {
    var editing by remember { mutableStateOf(false) }
    val advanced = filter.copy(kinds = emptySet(), favoritesOnly = false, progress = null).active
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            for (kind in listOf(MediaKind.MOVIE, MediaKind.SERIES, MediaKind.GAME, MediaKind.MUSIC)) {
                val active = kind in filter.kinds
                SearchPill(kind.label(), "searchFilter-${kind.name}", active, kind.icon) {
                    onChange(filter.copy(kinds = if (active) filter.kinds - kind else filter.kinds + kind))
                }
            }
            val quickRating = filter.minRating == 0 && filter.maxRating == null
            if (!LocalShellCompact.current || filter.progress != null) {
                VerticalDivider(Modifier.height(20.dp))
                for (mode in ProgressFilter.entries) {
                    val text = if (mode == ProgressFilter.ACTIVE) Res.string.discover_active else Res.string.discover_finished
                    SearchPill(stringResource(text), "searchPhase-" + mode.name, filter.progress == mode) {
                        onChange(filter.copy(progress = mode.takeUnless { it == filter.progress }))
                    }
                }
                if (quickRating || filter.minRating == null && filter.maxRating == null) {
                    SearchPill(stringResource(Res.string.shelves_rated), "searchRated", quickRating) {
                        onChange(filter.copy(minRating = if (quickRating) null else 0))
                    }
                }
            }
            SearchPill(stringResource(Res.string.filter_favorites), "searchFavorites", filter.favoritesOnly) {
                onChange(filter.copy(favoritesOnly = !filter.favoritesOnly))
            }
            if (!quickRating && (filter.minRating != null || filter.maxRating != null)) {
                val bounds = ratingText(filter.minRating ?: 0) + "–" + ratingText(filter.maxRating ?: 20)
                SearchPill(stringResource(Res.string.my_rating) + " " + bounds, "searchRating", true) {
                    onChange(filter.copy(minRating = null, maxRating = null))
                }
            }
            if (filter.fromYear != null || filter.toYear != null) {
                val bounds = (filter.fromYear?.toString() ?: "") + "–" + (filter.toYear?.toString() ?: "")
                SearchPill(stringResource(Res.string.query_year) + " " + bounds, "searchYear", true) {
                    onChange(filter.copy(fromYear = null, toYear = null))
                }
            }
            if (filter.activityFrom != null || filter.activityTo != null) {
                val range = (filter.activityFrom?.toString() ?: "…") + " – " + (filter.activityTo?.toString() ?: "…")
                SearchPill(range, "searchActivity", true) {
                    onChange(filter.copy(activityFrom = null, activityTo = null))
                }
            }
            for (status in filter.statuses) {
                SearchPill(status.kind.label() + " · " + status.label(), "searchRemove-" + status.name, true) {
                    onChange(filter.copy(statuses = filter.statuses - status))
                }
            }
            for (tag in filter.tags) SearchPill("#$tag", "searchRemoveTag-$tag", true) {
                onChange(filter.copy(tags = filter.tags - tag))
            }
        }
        FilterChip(
            selected = advanced, onClick = { editing = true },
            label = { Text(stringResource(Res.string.query_filters), style = MaterialTheme.typography.labelMedium) },
            leadingIcon = { StitchIcon(Glyph.Filter, Modifier.size(16.dp)) },
            shape = CircleShape, modifier = Modifier.testTag("searchAdvanced"),
        )
        if (LocalShellCompact.current && filter.active) {
            ShellButton(Glyph.Close, stringResource(Res.string.shell_reset), "resetSearchFilters") {
                onChange(SearchFilter())
            }
        }
    }
    if (editing) FilterEditor(filter, availableTags, { editing = false }) {
        editing = false
        onChange(it)
    }
}

@Composable
internal fun SearchPill(text: String, tag: String, active: Boolean, icon: Glyph? = null, toggle: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.testTag(tag).toggleable(active, role = Role.Checkbox) { toggle() }.heightIn(min = 48.dp),
        contentAlignment = Alignment.Center,
    ) {
        val ink = if (active) colors.onPrimary else colors.onSurfaceVariant
        Row(Modifier.background(if (active) colors.primary else colors.surfaceContainerLow, CircleShape)
            .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (!LocalShellCompact.current && icon != null) StitchIcon(icon, Modifier.size(16.dp), ink)
            Text(text, style = MaterialTheme.typography.labelMedium, color = ink)
        }
    }
}

@Composable
private fun FilterEditor(
    initial: SearchFilter,
    availableTags: Flow<List<String>>,
    cancel: () -> Unit,
    apply: (SearchFilter) -> Unit,
) {
    var favorite by remember { mutableStateOf(initial.favoritesOnly) }
    var min by remember { mutableStateOf(initial.minRating?.let(::ratingText).orEmpty()) }
    var max by remember { mutableStateOf(initial.maxRating?.let(::ratingText).orEmpty()) }
    var from by remember { mutableStateOf(initial.fromYear?.toString().orEmpty()) }
    var to by remember { mutableStateOf(initial.toYear?.toString().orEmpty()) }
    var selected by remember { mutableStateOf(initial.tags) }
    var statuses by remember { mutableStateOf(initial.statuses) }
    var start by remember { mutableStateOf(initial.activityFrom?.toString().orEmpty()) }
    var end by remember { mutableStateOf(initial.activityTo?.toString().orEmpty()) }
    var failed by remember { mutableStateOf(false) }
    val labels by remember(availableTags) { availableTags.catch { failed = true } }.collectAsState(initial = null)
    val low = parseRating(min.trim())
    val high = parseRating(max.trim())
    val first = from.trim().toIntOrNull()?.takeIf { it in 1..9999 }
    val last = to.trim().toIntOrNull()?.takeIf { it in 1..9999 }
    val validRating = (min.isBlank() || low != null) && (max.isBlank() || high != null) && (low ?: 0) <= (high ?: 20)
    val validYear = (from.isBlank() || first != null) && (to.isBlank() || last != null) && (first ?: 1) <= (last ?: 9999)
    val after = activityDate(start.trim())
    val before = activityDate(end.trim())
    val validDates = (start.isBlank() || after != null) && (end.isBlank() || before != null) &&
        (after == null || before == null || after <= before)
    Dialog(onDismissRequest = cancel) {
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLowest) {
            Column(Modifier.widthIn(max = 520.dp).imePadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(Res.string.query_filters), Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleLarge)
                LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).testTag("searchFilterOptions")) {
                    item {
                        FilterChip(
                            selected = favorite, onClick = { favorite = !favorite },
                            label = { Text(stringResource(Res.string.filter_favorites)) },
                            leadingIcon = { StitchIcon(if (favorite) Glyph.Check else Glyph.Heart, Modifier.size(16.dp)) },
                            modifier = Modifier.testTag("searchOnlyFavorites"),
                        )
                        FilterBounds("Rating", stringResource(Res.string.query_rating),
                            min, { min = it }, max, { max = it }, KeyboardType.Decimal,
                            if (validRating) null else stringResource(Res.string.query_bad_rating))
                        FilterBounds("Year", stringResource(Res.string.query_year),
                            from, { from = it }, to, { to = it }, KeyboardType.Number,
                            if (validYear) null else stringResource(Res.string.query_bad_year))
                        Text(stringResource(Res.string.query_year_hint), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    item {
                        Text(stringResource(Res.string.query_activity), Modifier.padding(top = 12.dp),
                            style = MaterialTheme.typography.titleSmall)
                        Text(stringResource(Res.string.query_activity_hint), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedTextField(start, { start = it }, Modifier.fillMaxWidth().testTag("searchActivityFrom"),
                            singleLine = true, isError = !validDates,
                            label = { Text(stringResource(Res.string.query_start_date)) })
                        OutlinedTextField(end, { end = it }, Modifier.fillMaxWidth().testTag("searchActivityTo"),
                            singleLine = true, isError = !validDates,
                            label = { Text(stringResource(Res.string.query_end_date)) })
                        if (!validDates) Text(stringResource(Res.string.query_activity_error),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    item {
                        Text(stringResource(Res.string.query_status), Modifier.padding(top = 12.dp),
                            style = MaterialTheme.typography.titleSmall)
                        Text(stringResource(Res.string.query_status_hint), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    items(MediaKind.entries) { kind ->
                        Text(kind.label(), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (status in SearchStatus.entries.filter { it.kind == kind }) {
                                val active = status in statuses
                                FilterChip(
                                    active, { statuses = if (active) statuses - status else statuses + status },
                                    label = { Text(status.label()) },
                                    modifier = Modifier.testTag("searchStatus-" + status.name),
                                )
                            }
                        }
                    }
                    item {
                        Text(stringResource(Res.string.query_tags), Modifier.padding(top = 12.dp),
                            style = MaterialTheme.typography.titleSmall)
                        when {
                            failed -> Text(stringResource(Res.string.query_load_tags_error), color = MaterialTheme.colorScheme.error)
                            labels == null -> BusyBar()
                            labels.isNullOrEmpty() -> Text(stringResource(Res.string.query_empty_tags))
                        }
                    }
                    items((labels.orEmpty() + initial.tags).distinct(), key = { it }) { label ->
                        val active = label in selected
                        Row(Modifier.fillMaxWidth().testTag("searchTag-$label")
                            .toggleable(active, role = Role.Checkbox) {
                                selected = if (active) selected - label else selected + label
                            }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Checkbox(active, null)
                            Text(label, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(cancel) { Text(stringResource(Res.string.query_cancel)) }
                    Button(
                        onClick = {
                            apply(initial.copy(favoritesOnly = favorite, minRating = low, maxRating = high,
                                fromYear = first, toYear = last, tags = selected, statuses = statuses,
                                activityFrom = after, activityTo = before))
                        },
                        enabled = validYear && validRating && validDates, modifier = Modifier.testTag("applySearchFilters"),
                    ) { Text(stringResource(Res.string.query_apply)) }
                }
            }
        }
    }
}

private fun activityDate(text: String): LocalDate? {
    if (text.length != 10) return null
    return try {
        LocalDate.parse(text).takeIf { it.year in 1..9999 && it.toString() == text }
    } catch (_: IllegalArgumentException) {
        null
    }
}

@Composable
private fun SearchStatus.label() = stringResource(
    when (this) {
        SearchStatus.MOVIE_WATCHED -> Res.string.query_watched
        SearchStatus.MOVIE_UNWATCHED -> Res.string.query_unwatched
        SearchStatus.MOVIE_PROGRESS, SearchStatus.SERIES_PROGRESS -> Res.string.query_progress
        SearchStatus.GAME_BACKLOG -> Res.string.game_backlog
        SearchStatus.GAME_PLAYING -> Res.string.game_playing
        SearchStatus.GAME_PAUSED -> Res.string.game_paused
        SearchStatus.GAME_COMPLETED -> Res.string.game_completed
        SearchStatus.GAME_DROPPED -> Res.string.game_dropped
        SearchStatus.SERIES_STARTED -> Res.string.query_started
        SearchStatus.SERIES_NOT_STARTED -> Res.string.query_not_started
        SearchStatus.MUSIC_LISTENED -> Res.string.query_listened
        SearchStatus.MUSIC_UNPLAYED -> Res.string.query_unplayed
    },
)

@Composable
private fun FilterBounds(
    key: String, label: String, low: String, onLow: (String) -> Unit, high: String, onHigh: (String) -> Unit,
    keyboard: KeyboardType, error: String?,
) {
    Text(label, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(low, onLow, Modifier.weight(1f).testTag("searchMin$key"), singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = keyboard), isError = error != null,
            label = { Text(stringResource(Res.string.query_min)) })
        OutlinedTextField(high, onHigh, Modifier.weight(1f).testTag("searchMax$key"), singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = keyboard), isError = error != null,
            label = { Text(stringResource(Res.string.query_max)) })
    }
    if (error != null) Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
}
