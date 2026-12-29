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
import app.momently.media.SearchFilter
import app.momently.resources.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun SearchFilterBar(
    filter: SearchFilter,
    availableTags: Flow<List<String>>,
    onChange: (SearchFilter) -> Unit,
) {
    var editing by remember { mutableStateOf(false) }
    val advanced = filter.copy(kinds = emptySet(), favoritesOnly = false).active
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        FilterChip(
            selected = advanced, onClick = { editing = true },
            label = { Text(stringResource(Res.string.query_filters), style = MaterialTheme.typography.labelMedium) },
            leadingIcon = { StitchIcon(Glyph.Filter, Modifier.size(16.dp)) },
            shape = CircleShape, modifier = Modifier.testTag("searchAdvanced"),
        )
        Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            for (kind in listOf(MediaKind.MOVIE, MediaKind.SERIES, MediaKind.GAME, MediaKind.MUSIC)) {
                val active = kind in filter.kinds
                SearchPill(kind.label(), "searchFilter-${kind.name}", active) {
                    onChange(filter.copy(kinds = if (active) filter.kinds - kind else filter.kinds + kind))
                }
            }
            SearchPill(stringResource(Res.string.filter_favorites), "searchFavorites", filter.favoritesOnly) {
                onChange(filter.copy(favoritesOnly = !filter.favoritesOnly))
            }
            if (filter.minRating != null || filter.maxRating != null) {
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
            for (tag in filter.tags) SearchPill("#$tag", "searchRemoveTag-$tag", true) {
                onChange(filter.copy(tags = filter.tags - tag))
            }
        }
        if (filter.active) {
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
private fun SearchPill(text: String, tag: String, active: Boolean, toggle: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.testTag(tag).toggleable(active, role = Role.Checkbox) { toggle() }.heightIn(min = 48.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text,
            Modifier.background(if (active) colors.primary else colors.surfaceContainerLow, CircleShape)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            style = MaterialTheme.typography.labelMedium,
            color = if (active) colors.onPrimary else colors.onSurfaceVariant,
        )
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
    var failed by remember { mutableStateOf(false) }
    val labels by remember(availableTags) { availableTags.catch { failed = true } }.collectAsState(initial = null)
    val low = parseRating(min.trim())
    val high = parseRating(max.trim())
    val first = from.trim().toIntOrNull()?.takeIf { it in 1..9999 }
    val last = to.trim().toIntOrNull()?.takeIf { it in 1..9999 }
    val validRating = (min.isBlank() || low != null) && (max.isBlank() || high != null) && (low ?: 0) <= (high ?: 20)
    val validYear = (from.isBlank() || first != null) && (to.isBlank() || last != null) && (first ?: 1) <= (last ?: 9999)
    Dialog(onDismissRequest = cancel) {
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLowest) {
            Column(Modifier.widthIn(max = 520.dp).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                        Text(stringResource(Res.string.query_tags), Modifier.padding(top = 12.dp),
                            style = MaterialTheme.typography.titleSmall)
                        when {
                            failed -> Text(stringResource(Res.string.query_load_tags_error), color = MaterialTheme.colorScheme.error)
                            labels == null -> LinearProgressIndicator()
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
                        onClick = { apply(SearchFilter(initial.kinds, favorite, low, high, first, last, selected)) },
                        enabled = validYear && validRating, modifier = Modifier.testTag("applySearchFilters"),
                    ) { Text(stringResource(Res.string.query_apply)) }
                }
            }
        }
    }
}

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
