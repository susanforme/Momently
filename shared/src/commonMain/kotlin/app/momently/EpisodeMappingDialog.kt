package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import org.jetbrains.compose.resources.stringResource

@Composable
private fun EpisodeOrder.label() = stringResource(when (this) {
    EpisodeOrder.BROADCAST -> Res.string.emap_broadcast
    EpisodeOrder.SPECIAL -> Res.string.emap_special
    EpisodeOrder.DVD -> Res.string.emap_dvd
})

@Composable
private fun EpisodeCandidate.caption(): String = listOf(
    key.source.takeUnless { it == "LOCAL" }.orEmpty(), key.order.label(), "S${season}E$number",
    facts.title, facts.original, facts.date?.toString().orEmpty(),
).filter(String::isNotBlank).distinct().joinToString(" · ")

@Composable
internal fun MappingFacts(
    mappings: EpisodeMappings, candidate: EpisodeCandidate, season: Boolean = false,
) {
    val info = if (season) candidate.seasonFacts else candidate.facts
    if (season && info == EpisodeFacts()) return
    Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        info.imageRef?.let { ref ->
            val image by remember(candidate.key, ref, mappings) {
                mappings.artwork(candidate.key, ref).catch { emit(null) }
            }.collectAsState(null)
            image?.let { CoverImage(it, info.title, Modifier.width(76.dp).height(84.dp)) }
        }
        Column(Modifier.weight(1f)) {
            val title = if (season) listOf(info.title, info.original, info.date?.toString().orEmpty())
                .filter(String::isNotBlank).distinct().joinToString(" · ") else candidate.caption()
            if (title.isNotBlank()) Text(title, style = MaterialTheme.typography.labelLarge)
            if (info.synopsis.isNotBlank()) Text(info.synopsis, style = MaterialTheme.typography.bodySmall)
            if (info.credits.isNotBlank()) Text(info.credits, style = MaterialTheme.typography.bodySmall)
            if (!season && candidate.key.source == ProviderId.TVMAZE.name) {
                TvMazeEpisodeCredit(EpisodeOrigin(ProviderId.TVMAZE, candidate.key.scope, candidate.key.id))
            }
        }
    }
}

@Composable
internal fun MappingButton(
    entry: SeriesEntry, store: EpisodeMappings, initialSeason: Int, links: List<EpisodeMapping>,
) {
    var visible by remember { mutableStateOf(false) }
    StitchTextButton({ visible = true }, Modifier.testTag("seriesMappings")) {
        Text(stringResource(Res.string.emap_title))
    }
    if (visible) EpisodeMappingDialog(entry, store, initialSeason, links) { visible = false }
}

@Composable
internal fun EpisodeMappingDialog(
    entry: SeriesEntry, store: EpisodeMappings, initialSeason: Int, links: List<EpisodeMapping>,
    incoming: EpisodeCandidate? = null, close: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val compact = LocalShellCompact.current
    val local = remember(entry.seasons) {
        entry.seasons.flatMap { section -> section.episodes.map { it.id to (section.number to it) } }.toMap()
    }
    var order by remember { mutableStateOf(if (initialSeason == 0) EpisodeOrder.SPECIAL else EpisodeOrder.DVD) }
    var season by remember { mutableStateOf(initialSeason.coerceAtLeast(1).toString()) }
    var number by remember { mutableStateOf("") }
    val s = if (order == EpisodeOrder.SPECIAL) 0 else season.toIntOrNull() ?: -1
    val n = number.toIntOrNull() ?: 0
    val localKey = EpisodeMappingKey("LOCAL", entry.id, order, "S${s}E$n")
    val existing = links.firstOrNull { it.candidate.key == localKey }?.candidate
    val episodeInfo = remember(existing) { FactsDraft(existing?.facts ?: EpisodeFacts()) }
    val seasonInfo = remember(existing) { FactsDraft(existing?.seasonFacts ?: EpisodeFacts()) }
    var showInfo by remember { mutableStateOf(false) }
    var candidate by remember { mutableStateOf(incoming) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var unlink by remember { mutableStateOf(false) }
    val target = candidate
    // Freeze the reviewed set until the user explicitly reopens the comparison.
    val previous = remember(target) { links.firstOrNull { it.candidate.key == target?.key } }
    val comparison = remember(target) { target?.let { entry.compareEpisode(it, links) } }
    var selected by remember(target) { mutableStateOf(comparison?.suggested.orEmpty()) }
    fun save(ids: Set<String>) {
        if (busy || target == null) return
        busy = true
        failed = false
        scope.launch {
            try {
                store.apply(entry.id, target, ids, previous)
                close()
            } catch (c: CancellationException) { throw c }
            catch (_: Exception) { failed = true }
            finally { busy = false }
        }
    }
    fun back() {
        if (busy) return
        if (unlink) unlink = false
        else if (target != null && incoming == null) { candidate = null; failed = false }
        else close()
    }
    Dialog(onDismissRequest = ::back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val title = stringResource(Res.string.board_map_title, entry.details.title)
        Surface(Modifier.widthIn(max = 1024.dp).fillMaxWidth().fillMaxHeight(if (compact) 1f else .9f)
            .imePadding().testTag("mappingBoard").semantics { paneTitle = title }, shape = PanelShape,
            color = MaterialTheme.colorScheme.surfaceContainerLowest) {
            Column {
                val inlineOrders = !compact && layoutFontScale <= 1.15f
                BoardHeader(title, "mappingBack", ::back) {
                    if (inlineOrders && target == null) MappingOrders(order) { order = it }
                }
                Column(Modifier.weight(1f).padding(horizontal = if (compact) 16.dp else 24.dp,
                    vertical = if (compact) 12.dp else 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (target != null) BoardHeading(stringResource(Res.string.board_map_review))
                    else if (!inlineOrders) MappingOrders(order) { order = it }
                    val matching = remember(order, links) { links.filter { it.candidate.key.order == order } }
                    key(target?.key, order) {
                        MappingRows(Modifier.weight(1f), store, target, comparison, selected) {
                            if (target == null) {
                                item {
                                    BoardCard(Modifier.fillMaxWidth(), shape = PanelShape) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            if (order != EpisodeOrder.SPECIAL) StitchTextField(season,
                                                { season = it.take(9).filter(Char::isDigit) }, Modifier.weight(1f).testTag("mapSeason"),
                                                singleLine = true, label = { Text(stringResource(Res.string.emap_season)) })
                                            StitchTextField(number, { number = it.take(9).filter(Char::isDigit) },
                                                Modifier.weight(1f).testTag("mapEpisode"), singleLine = true,
                                                label = { Text(stringResource(Res.string.emap_episode)) })
                                        }
                                        StitchTextField(episodeInfo.value.title, { episodeInfo.value = episodeInfo.value.copy(title = it.take(512)) },
                                            Modifier.fillMaxWidth().testTag("mapTitle"), singleLine = true,
                                            label = { Text(stringResource(Res.string.emap_name)) })
                                        StitchTextButton({ showInfo = !showInfo }, Modifier.testTag("mapInfo")) {
                                            Text(stringResource(Res.string.emap_details))
                                        }
                                        if (showInfo) {
                                            FactsFields(episodeInfo)
                                            HorizontalDivider(Modifier.padding(vertical = 8.dp))
                                            Text(stringResource(Res.string.season_details))
                                            StitchTextField(seasonInfo.value.title,
                                                { seasonInfo.value = seasonInfo.value.copy(title = it.take(512)) },
                                                Modifier.fillMaxWidth(), singleLine = true,
                                                label = { Text(stringResource(Res.string.emap_name)) })
                                            FactsFields(seasonInfo)
                                        }
                                        StitchButton({
                                            candidate = EpisodeCandidate(localKey, s, n, episodeInfo.snapshot(), seasonInfo.snapshot())
                                        }, Modifier.testTag("mapCompare"), shape = PanelShape,
                                            enabled = s >= 0 && n > 0 && episodeInfo.valid && seasonInfo.valid) {
                                            Text(stringResource(Res.string.emap_review))
                                        }
                                    }
                                }
                                item { BoardHeading(stringResource(Res.string.board_map_stable, matching.size)) }
                                if (matching.isEmpty()) item { Text(stringResource(Res.string.board_map_empty),
                                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                items(matching) { link ->
                                    val saved = link.localEpisodeIds.mapNotNull { local[it] }
                                    BoardCard(Modifier.fillMaxWidth().testTag("stableMapping-" + link.candidate.key.id), shape = PanelShape) {
                                        MappingFacts(store, link.candidate)
                                        HorizontalDivider()
                                        saved.forEach { (seasonNo, episode) ->
                                            MappingIdentity(seasonNo, episode)
                                        }
                                        StitchTextButton({ candidate = link.candidate }, Modifier.testTag("mapReview-" + link.candidate.key.id)) {
                                            Text(stringResource(Res.string.emap_change))
                                        }
                                    }
                                }
                            } else if (comparison != null) {
                                item {
                                    BoardLabel(stringResource(Res.string.emap_local))
                                    if (comparison.matches.isEmpty()) Text(stringResource(Res.string.board_map_none))
                                }
                                items(comparison.matches, key = { it.episode.id }) { match ->
                                    val id = match.episode.id
                                    val checked = id in selected
                                    Row(Modifier.fillMaxWidth().testTag("mapPick-" + id).heightIn(min = 48.dp)
                                        .toggleable(checked, !busy, Role.Checkbox) {
                                            selected = if (it) selected + id else selected - id
                                        }, verticalAlignment = Alignment.CenterVertically) {
                                        StitchCheckbox(checked, null, enabled = !busy)
                                        Column(Modifier.weight(1f).padding(start = 8.dp)) {
                                            MappingIdentity(match.season, match.episode)
                                            val evidence = listOfNotNull(
                                                if (match.identity) stringResource(Res.string.emap_id) else null,
                                                if (match.title) stringResource(Res.string.emap_title_match) else null,
                                                if (match.date) stringResource(Res.string.emap_date_match) else null,
                                                if (match.number) stringResource(Res.string.emap_number_match) else null,
                                            )
                                            if (evidence.isNotEmpty()) Text(evidence.joinToString(" · "), style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (failed) Text(stringResource(Res.string.emap_error), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        color = MaterialTheme.colorScheme.error)
                    if (busy) BusyBar(Modifier.fillMaxWidth())
                    if (unlink) Text(stringResource(Res.string.emap_unlink_confirm))
                    HorizontalDivider()
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                        StitchTextButton(::back, Modifier.testTag("mapCancel"), enabled = !busy) { Text(stringResource(Res.string.cancel_label)) }
                        if (previous != null) StitchOutlinedButton({ if (unlink) save(emptySet()) else unlink = true }, shape = PanelShape,
                            modifier = Modifier.testTag(if (unlink) "mapUnlinkConfirm" else "mapUnlink"), enabled = !busy) {
                            Text(stringResource(Res.string.emap_unlink))
                        }
                        if (!unlink && target != null) StitchButton({ save(selected) }, Modifier.testTag("mapSave"),
                            enabled = selected.isNotEmpty() && !busy, shape = PanelShape) {
                            Text(stringResource(if (selected.size > 1) Res.string.board_map_multi else Res.string.emap_save, selected.size))
                        }
                    }
                }
            }
        }
    }
}


@Composable
private fun MappingOrders(order: EpisodeOrder, select: (EpisodeOrder) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = PanelShape, color = colors.surfaceContainerLow) {
        FlowRow(Modifier.padding(4.dp).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (item in listOf(EpisodeOrder.BROADCAST, EpisodeOrder.DVD, EpisodeOrder.SPECIAL)) {
                val chosen = item == order
                Surface(shape = MaterialTheme.shapes.small, color = if (chosen) colors.surfaceContainerLowest else colors.surfaceContainerLow,
                    border = if (chosen) androidx.compose.foundation.BorderStroke(1.dp, colors.outlineVariant) else null) {
                    Box(Modifier.testTag("mapOrder-" + item.name).selectable(chosen, role = Role.RadioButton) { select(item) }
                        .heightIn(min = if (LocalShellCompact.current) 48.dp else 24.dp).padding(horizontal = 8.dp),
                        contentAlignment = Alignment.Center) {
                        Text(item.label(), style = if (LocalShellCompact.current) MaterialTheme.typography.labelMedium
                            else MaterialTheme.typography.labelSmall,
                            color = if (chosen) colors.onSurface else colors.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

private fun episodeCode(season: Int, number: Int) =
    "S" + season.toString().padStart(2, '0') + "E" + number.toString().padStart(2, '0')

@Composable
private fun MappingIdentity(season: Int, episode: SeriesEpisode) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically) {
            BoardLabel(episodeCode(season, episode.number), mono = true)
            if (episode.title.isNotBlank()) Text(episode.title, style = MaterialTheme.typography.titleSmall)
            BoardLabel(when {
                episode.watched -> stringResource(Res.string.filter_watched)
                episode.progressMinutes > 0 -> episodeProgressLabel(episode.progressMinutes)
                else -> stringResource(Res.string.series_unplayed)
            })
        }
        val dates = listOfNotNull(
            episode.airedOn?.let { stringResource(Res.string.episode_aired, it.toString()) },
            episode.watches.mapNotNull { it.date }.maxOrNull()?.let { stringResource(Res.string.record_latest, it.toString()) },
            if (season == 0) stringResource(Res.string.board_map_special) else null,
        )
        if (dates.isNotEmpty()) Text(dates.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun MappingRows(
    modifier: Modifier, store: EpisodeMappings, target: EpisodeCandidate?, comparison: EpisodeComparison?, selected: Set<String>,
    rows: LazyListScope.() -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val split = target != null && maxWidth >= 640.dp * layoutFontScale
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val list = @Composable {
                LazyColumn(Modifier.fillMaxWidth().testTag("mappingRows"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (!split && target != null) item {
                        BoardCard(Modifier.fillMaxWidth(), shape = PanelShape, emphasized = true) { MappingSource(store, target, comparison, selected) }
                    }
                    rows()
                }
            }
            if (split) {
                BoardCard(Modifier.weight(1f).testTag("mappingLocal"), shape = PanelShape) { list() }
                BoardCard(Modifier.weight(1f).testTag("mappingSource"), shape = PanelShape, emphasized = true) {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        MappingSource(store, target, comparison, selected)
                    }
                }
            } else Box(Modifier.weight(1f)) { list() }
        }
    }
}

@Composable
private fun MappingSource(
    store: EpisodeMappings, target: EpisodeCandidate, comparison: EpisodeComparison?, selected: Set<String>,
) {
    BoardLabel(stringResource(Res.string.emap_source) + " · " + target.key.order.label())
    val selectedNames = comparison?.matches.orEmpty().filter { it.episode.id in selected }
        .joinToString(" + ") { episodeCode(it.season, it.episode.number) }
    Text(if (selectedNames.isBlank()) stringResource(Res.string.board_map_choose)
        else stringResource(Res.string.board_map_local_id) + " · " + selectedNames,
        Modifier.testTag("mappingSelection"), style = MaterialTheme.typography.titleMedium)
    MappingFacts(store, target, season = true)
    MappingFacts(store, target)
    Text(stringResource(Res.string.emap_hint), style = MaterialTheme.typography.bodySmall)
    if (comparison?.ambiguous == true) Text(stringResource(Res.string.emap_ambiguous),
        Modifier.testTag("mapAmbiguous").semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.error)
}

private class FactsDraft(initial: EpisodeFacts) {
    var value by mutableStateOf(initial)
    var air by mutableStateOf(initial.date?.toString().orEmpty())
    private val date get() = runCatching { LocalDate.parse(air) }.getOrNull()?.takeIf { it.year in 1..9999 }
    val valid get() = air.isEmpty() || date != null

    fun snapshot() = value.copy(title = value.title.trim(), original = value.original.trim(), date = date)
}

@Composable
private fun FactsFields(draft: FactsDraft) {
    StitchTextField(draft.value.original, { draft.value = draft.value.copy(original = it.take(512)) },
        Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(Res.string.movie_original_title)) })
    StitchTextField(draft.air, { draft.air = it.take(10) }, Modifier.fillMaxWidth(), singleLine = true,
        label = { Text(stringResource(Res.string.episode_air)) }, isError = !draft.valid)
    if (!draft.valid) Text(stringResource(Res.string.episode_bad_air), color = MaterialTheme.colorScheme.error)
    StitchTextField(draft.value.synopsis, { draft.value = draft.value.copy(synopsis = it.take(8192)) },
        Modifier.fillMaxWidth(), maxLines = 4, label = { Text(stringResource(Res.string.movie_synopsis)) })
    StitchTextField(draft.value.credits, { draft.value = draft.value.copy(credits = it.take(2048)) },
        Modifier.fillMaxWidth(), maxLines = 3, label = { Text(stringResource(Res.string.metadata_tmdb_credits)) })
}
