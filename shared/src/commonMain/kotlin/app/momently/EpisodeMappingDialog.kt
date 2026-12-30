package app.momently

import androidx.compose.foundation.layout.*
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
    TextButton({ visible = true }, Modifier.testTag("seriesMappings")) {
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
        Surface(Modifier.widthIn(max = if (target == null) 520.dp else 820.dp).fillMaxWidth().heightIn(max = 620.dp).imePadding(), shape = PanelShape) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(Res.string.emap_title), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                MappingRows(Modifier.weight(1f, false), store, target, comparison) {
                    if (target == null) {
                        item {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                for (item in EpisodeOrder.entries) FilterChip(order == item, { order = item },
                                    { Text(item.label()) }, Modifier.testTag("mapOrder-" + item.name))
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (order != EpisodeOrder.SPECIAL) OutlinedTextField(season,
                                    { season = it.take(9).filter(Char::isDigit) }, Modifier.weight(1f).testTag("mapSeason"),
                                    singleLine = true, label = { Text(stringResource(Res.string.emap_season)) })
                                OutlinedTextField(number, { number = it.take(9).filter(Char::isDigit) },
                                    Modifier.weight(1f).testTag("mapEpisode"), singleLine = true,
                                    label = { Text(stringResource(Res.string.emap_episode)) })
                            }
                            OutlinedTextField(episodeInfo.value.title, { episodeInfo.value = episodeInfo.value.copy(title = it.take(512)) },
                                Modifier.fillMaxWidth().testTag("mapTitle"), singleLine = true,
                                label = { Text(stringResource(Res.string.emap_name)) })
                            TextButton({ showInfo = !showInfo }, Modifier.testTag("mapInfo")) {
                                Text(stringResource(Res.string.emap_details))
                            }
                            if (showInfo) {
                                FactsFields(episodeInfo)
                                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                                Text(stringResource(Res.string.season_details))
                                OutlinedTextField(seasonInfo.value.title,
                                    { seasonInfo.value = seasonInfo.value.copy(title = it.take(512)) },
                                    Modifier.fillMaxWidth(), singleLine = true,
                                    label = { Text(stringResource(Res.string.emap_name)) })
                                FactsFields(seasonInfo)
                            }
                            Button({
                                candidate = EpisodeCandidate(localKey, s, n, episodeInfo.snapshot(), seasonInfo.snapshot())
                            }, Modifier.testTag("mapCompare"),
                                enabled = s >= 0 && n > 0 && episodeInfo.valid && seasonInfo.valid) {
                                Text(stringResource(Res.string.emap_review))
                            }
                        }
                        items(links) { link ->
                            HorizontalDivider()
                            MappingFacts(store, link.candidate)
                            TextButton({ candidate = link.candidate }, Modifier.testTag("mapReview-" + link.candidate.key.id)) {
                                Text(stringResource(Res.string.emap_change))
                            }
                        }
                    } else if (comparison != null) {
                        item {
                            Text(stringResource(Res.string.emap_local), style = MaterialTheme.typography.labelLarge)
                        }
                        items(comparison.matches, key = { it.episode.id }) { match ->
                            val id = match.episode.id
                            val checked = id in selected
                            Row(Modifier.fillMaxWidth().testTag("mapPick-" + id).heightIn(min = 48.dp)
                                .toggleable(checked, !busy, Role.Checkbox) {
                                    selected = if (it) selected + id else selected - id
                                }, verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked, null)
                                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                                    Text(listOf("S${match.season}E${match.episode.number}", match.episode.title,
                                        match.episode.airedOn?.toString().orEmpty()).filter(String::isNotBlank).joinToString(" · "))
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
                if (failed) Text(stringResource(Res.string.emap_error), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = MaterialTheme.colorScheme.error)
                if (busy) BusyBar(Modifier.fillMaxWidth())
                if (unlink) Text(stringResource(Res.string.emap_unlink_confirm))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(::back, Modifier.testTag("mapCancel"), enabled = !busy) { Text(stringResource(Res.string.cancel_label)) }
                    if (previous != null) TextButton({ if (unlink) save(emptySet()) else unlink = true },
                        Modifier.testTag(if (unlink) "mapUnlinkConfirm" else "mapUnlink"), enabled = !busy) {
                        Text(stringResource(Res.string.emap_unlink))
                    }
                    if (!unlink && target != null) Button({ save(selected) }, Modifier.testTag("mapSave"),
                        enabled = selected.isNotEmpty() && !busy) {
                        Text(stringResource(Res.string.emap_save, selected.size))
                    }
                }
            }
        }
    }
}


@Composable
private fun MappingRows(
    modifier: Modifier, store: EpisodeMappings, target: EpisodeCandidate?, comparison: EpisodeComparison?,
    rows: LazyListScope.() -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val split = target != null && maxWidth >= 600.dp
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            if (split) {
                Column(Modifier.weight(.9f).verticalScroll(rememberScrollState())) {
                    MappingSource(store, target, comparison)
                }
            }
            LazyColumn(Modifier.weight(1f).testTag("mappingRows"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!split && target != null) item { MappingSource(store, target, comparison) }
                rows()
            }
        }
    }
}

@Composable
private fun MappingSource(store: EpisodeMappings, target: EpisodeCandidate, comparison: EpisodeComparison?) {
    Text(stringResource(Res.string.emap_source), style = MaterialTheme.typography.labelLarge)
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
    OutlinedTextField(draft.value.original, { draft.value = draft.value.copy(original = it.take(512)) },
        Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(Res.string.movie_original_title)) })
    OutlinedTextField(draft.air, { draft.air = it.take(10) }, Modifier.fillMaxWidth(), singleLine = true,
        label = { Text(stringResource(Res.string.episode_air)) }, isError = !draft.valid)
    if (!draft.valid) Text(stringResource(Res.string.episode_bad_air), color = MaterialTheme.colorScheme.error)
    OutlinedTextField(draft.value.synopsis, { draft.value = draft.value.copy(synopsis = it.take(8192)) },
        Modifier.fillMaxWidth(), maxLines = 4, label = { Text(stringResource(Res.string.movie_synopsis)) })
    OutlinedTextField(draft.value.credits, { draft.value = draft.value.copy(credits = it.take(2048)) },
        Modifier.fillMaxWidth(), maxLines = 3, label = { Text(stringResource(Res.string.metadata_tmdb_credits)) })
}
