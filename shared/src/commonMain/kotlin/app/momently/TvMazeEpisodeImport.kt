package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun TvMazeEpisodeCredit(origin: EpisodeOrigin) {
    if (origin.provider == ProviderId.TVMAZE) {
        CreditLink("episodes", origin.externalId, Res.string.maze_credit)
    }
}

@Composable
private fun CreditLink(section: String, id: String, label: StringResource) {
    val valid = id.toLongOrNull()?.let { it > 0 && it.toString() == id } == true
    val handler = LocalUriHandler.current
    var failed by remember(id) { mutableStateOf(false) }
    StitchTextButton({
        failed = runCatching { handler.openUri("https://www.tvmaze.com/$section/$id") }.isFailure
    }, Modifier.testTag("mazeCredit-$id"), enabled = valid) {
        Text(stringResource(label), style = MaterialTheme.typography.labelSmall)
    }
    if (failed) Text(stringResource(Res.string.metadata_browse_failed), color = MaterialTheme.colorScheme.error)
}

@Composable
internal fun TvMazeEpisodeAction(
    entry: SeriesEntry, library: SeriesLibrary, saved: (Int) -> Unit,
) {
    val sources = LocalSources.current
    val links = remember(entry.id, sources.store) {
        sources.store.links(MediaRef(MediaKind.SERIES, entry.id)).catch { emit(emptyList()) }
    }.collectAsState(emptyList()).value
    val link = links.firstOrNull { it.provider == ProviderId.TVMAZE } ?: return
    key(entry.id, link.externalId) {
        var open by remember { mutableStateOf(false) }
        var added by remember { mutableIntStateOf(0) }
        StitchTextButton({ added = 0; open = true }, Modifier.testTag("mazePreview")) {
            Text(stringResource(Res.string.maze_fetch))
        }
        if (added > 0) Text(stringResource(Res.string.maze_done, added),
            Modifier.testTag("mazeDone").semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodySmall)
        if (open) TvMazePreview(entry, library, link, sources.service, { open = false }) { season, count ->
            open = false
            added = count
            saved(season)
        }
    }
}

@Composable
private fun TvMazePreview(
    entry: SeriesEntry, library: SeriesLibrary, link: MetadataCandidate, service: MetadataService,
    close: () -> Unit, saved: (Int, Int) -> Unit,
) {
    var attempt by remember { mutableIntStateOf(0) }
    var catalog by remember { mutableStateOf<EpisodeCatalog?>(null) }
    var error by remember { mutableStateOf<StringResource?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // The dialog only exists after a manual request. Dismissal cancels the read.
    LaunchedEffect(attempt) {
        try {
            val result = service.episodes(ProviderId.TVMAZE, link.externalId)
            check(result.showId == link.externalId && result.provider == ProviderId.TVMAZE)
            catalog = result
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: ProviderBusyException) {
            error = Res.string.metadata_busy
        } catch (_: Exception) {
            error = Res.string.maze_failed
        }
    }
    Dialog(onDismissRequest = { if (!saving) close() }) {
        StitchDialogSurface(Modifier.widthIn(max = 540.dp).imePadding(), shape = PanelShape) {
            Column(Modifier.fillMaxWidth().padding(Gutter), verticalArrangement = Arrangement.spacedBy(Gap)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(entry.details.title, Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.titleLarge, maxLines = 2)
                    StitchTextButton(close, Modifier.testTag("mazeSkip"), enabled = !saving) {
                        Text(stringResource(Res.string.maze_skip))
                    }
                }
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(Gap)) {
                    Text(stringResource(Res.string.maze_header, link.title, link.externalId))
                    CreditLink("shows", link.externalId, Res.string.maze_source)
                    Text(stringResource(Res.string.maze_terms), style = MaterialTheme.typography.bodySmall)
                    val result = catalog
                    val failure = error
                    when {
                        failure != null -> {
                            Text(stringResource(failure), Modifier.testTag("mazeError").semantics {
                                liveRegion = LiveRegionMode.Polite
                            }, color = MaterialTheme.colorScheme.error)
                            StitchTextButton({ catalog = null; error = null; attempt++ }, Modifier.testTag("mazeRetry")) {
                                Text(stringResource(Res.string.load_again))
                            }
                        }
                        result == null || saving -> BusyBar(Modifier.fillMaxWidth())
                        else -> EpisodeSelection(entry, result, library.mappings) { season, ids ->
                            if (!saving) {
                                saving = true
                                scope.launch {
                                    try {
                                        val count = library.appendEpisodes(entry.id, result, ids)
                                        saved(season, count)
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        error = Res.string.maze_stale
                                    } finally {
                                        saving = false
                                    }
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
private fun EpisodeSelection(
    entry: SeriesEntry, catalog: EpisodeCatalog, mappings: EpisodeMappings?, confirm: (Int, Set<String>) -> Unit,
) {
    var matching by remember { mutableStateOf<EpisodeCandidate?>(null) }
    var unavailable by remember { mutableStateOf(false) }
    val links = if (mappings == null) emptyList() else remember(mappings, entry.id) {
        mappings.observe(entry.id).catch { unavailable = true; emit(emptyList()) }
    }.collectAsState(emptyList()).value
    if (unavailable) Text(stringResource(Res.string.emap_error), color = MaterialTheme.colorScheme.error)
    if (mappings != null) matching?.let { candidate ->
        EpisodeMappingDialog(entry, mappings, candidate.season, links, candidate) { matching = null }
    }
    if (catalog.skipped > 0) Text(stringResource(Res.string.maze_skipped, catalog.skipped),
        style = MaterialTheme.typography.bodySmall)
    val comparison = remember(entry, catalog) { TvMazeComparison(entry, catalog) }
    TvMazeDifferenceSummary(comparison)
    val seasons = remember(catalog) { catalog.episodes.groupBy { it.season } }
    if (seasons.isEmpty()) {
        Text(stringResource(Res.string.maze_empty))
        return
    }
    var season by remember(catalog) { mutableIntStateOf(seasons.keys.first()) }
    val rows = seasons.getValue(season)
    val available = remember(comparison, rows, links) {
        val linked = links.mapTo(mutableSetOf()) { it.candidate.key }
        rows.filterNot { it.asMapping(catalog).key in linked }.map { it.externalId }.toSet() - comparison.protectedIds
    }
    var selected by remember(season, available) { mutableStateOf(emptySet<String>()) }
    var confirming by remember(season, available) { mutableStateOf(false) }
    val desktop = LocalDesktopWindow.current != null
    val reviewFocus = remember { FocusRequester() }
    var wasConfirming by remember(season, available) { mutableStateOf(false) }
    LaunchedEffect(confirming) {
        // Focus the reversible action, never the button that writes to the library.
        if (desktop && confirming != wasConfirming && selected.isNotEmpty()) reviewFocus.requestFocus()
        wasConfirming = confirming
    }
    Text(stringResource(Res.string.maze_readonly), style = MaterialTheme.typography.bodySmall)
    if (!confirming) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(seasons.keys.toList(), key = { it }) { number ->
                val count = seasons.getValue(number).count { it.externalId in comparison.differences }
                StitchChoice(number == season, { season = number }, modifier = Modifier.testTag("mazeSeason-$number"),
                    label = {
                        val title = stringResource(Res.string.shelves_season, number)
                        Text(if (count == 0) title else title + " · " + stringResource(Res.string.maze_season_differences, count))
                    })
            }
        }
        if (available.isNotEmpty()) {
            StitchTextButton({ selected = if (selected == available) emptySet() else available }, Modifier.testTag("mazeAll")) {
                Text(stringResource(if (selected == available) Res.string.series_reset else Res.string.maze_select))
            }
        }
    }
    val summary = stringResource(Res.string.maze_count, selected.size, available.size, rows.size - available.size)
    Text(if (confirming) stringResource(Res.string.maze_review) + " · " + summary else summary,
        Modifier.testTag("mazeCount").semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.labelLarge)
    val visible = if (confirming) rows.filter { it.externalId in selected } else rows
    key(season, confirming) {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 260.dp).testTag("mazeEpisodes")) {
            items(visible, key = { it.externalId }) { item ->
                val id = item.externalId
                val eligible = id in available
                val checked = id in selected
                val select = if (confirming) Modifier else Modifier.toggleable(
                    checked, enabled = eligible, role = Role.Checkbox,
                ) { selected = if (it) selected + id else selected - id }
                Row(Modifier.fillMaxWidth().testTag("mazeEpisode-$id").then(select).heightIn(min = 48.dp)
                    .padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!confirming) StitchCheckbox(checked, null, enabled = eligible)
                    Column(Modifier.weight(1f)) {
                        TvMazeComparedTitle(item, comparison.differences[id])
                        item.airedOn?.let { Text(stringResource(Res.string.episode_aired, it.toString()),
                            style = MaterialTheme.typography.bodySmall) }
                        if (!eligible) Text(stringResource(Res.string.maze_existing),
                            style = MaterialTheme.typography.labelSmall)
                    }
                }
                if (!confirming && mappings != null && !unavailable && entry.seasons.any { it.episodes.isNotEmpty() }) {
                    StitchTextButton({ matching = item.asMapping(catalog) }, Modifier.testTag("mazeMap-$id")) {
                        Text(stringResource(Res.string.emap_link))
                    }
                }
            }
        }
    }
    if (confirming) {
        StitchButton({ confirm(season, selected) }, Modifier.testTag("mazeConfirm")) {
            Text(stringResource(Res.string.maze_commit, selected.size))
        }
        StitchTextButton({ confirming = false }, Modifier.focusRequester(reviewFocus).testTag("mazeBack")) {
            Text(stringResource(Res.string.maze_back))
        }
    } else {
        StitchButton({ confirming = true }, Modifier.focusRequester(reviewFocus).testTag("mazeReview"), enabled = selected.isNotEmpty()) {
            Text(stringResource(Res.string.maze_review))
        }
    }
}
