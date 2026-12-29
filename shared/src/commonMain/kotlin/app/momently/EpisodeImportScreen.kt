package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private object EpisodeImportPage : NavigationEventInfo()

private class EpisodeSelection(val review: EpisodeReview) {
    val existing = review.existing.associateBy { it.season to it.number }
    val missing = review.page.items.filter { it.season >= 0 && it.number > 0 && (it.season to it.number) !in existing }
    val regular = missing.filter { it.season > 0 }.map { it.id }
    var selected by mutableStateOf(emptySet<String>())
    var submitted by mutableStateOf<Int?>(null)
    var stale by mutableStateOf(false)
}

@Composable
internal fun EpisodeImportScreen(
    manager: ServerManager,
    profile: ServerProfile,
    binding: ServerBinding,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val list = rememberLazyListState()
    var selection by remember { mutableStateOf<EpisodeSelection?>(null) }
    var offsets by remember { mutableStateOf(listOf(0)) }
    var busy by remember { mutableStateOf<StringResource?>(null) }
    var failure by remember { mutableStateOf<StringResource?>(null) }
    var discard by remember { mutableStateOf<(() -> Unit)?>(null) }
    val current = selection
    val saving = busy == Res.string.server_saving

    fun run(label: StringResource, block: suspend () -> Unit) {
        if (busy != null) return
        busy = label
        failure = null
        scope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (label == Res.string.server_saving) current?.stale = true
                failure = when ((error as? ServerFailure)?.reason) {
                    ServerError.AUTH -> Res.string.server_expired
                    ServerError.ACCOUNT -> Res.string.server_mismatch
                    ServerError.FORBIDDEN -> Res.string.server_denied
                    ServerError.STALE -> Res.string.episodes_stale
                    ServerError.UNSUPPORTED -> Res.string.server_unsupported
                    ServerError.OFFLINE -> Res.string.server_network_error
                    else -> if (label == Res.string.server_saving) Res.string.episodes_save_error else Res.string.episodes_load_error
                }
            } finally {
                busy = null
            }
        }
    }

    fun leave(action: () -> Unit) {
        if (saving) return
        if (current != null && current.selected.isNotEmpty() && current.submitted == null) discard = action
        else action()
    }

    fun load(path: List<Int>) {
        leave {
            offsets = path
            selection = null
            run(Res.string.server_loading) {
                val result = manager.episodes(profile, binding, path.last())
                if (result.binding != binding || result.offset != path.last()) throw ServerFailure(ServerError.STALE)
                selection = EpisodeSelection(result)
            }
        }
    }

    fun back() {
        if (discard != null) discard = null else leave(onBack)
    }

    if (LocalNavigationEventDispatcherOwner.current != null) {
        NavigationBackHandler(state = rememberNavigationEventState(EpisodeImportPage), onBackCompleted = ::back)
    }
    LaunchedEffect(Unit) { load(offsets) }
    LaunchedEffect(current, current?.submitted, failure) {
        list.scrollToItem(0)
        if (!saving) focus.requestFocus()
    }

    Box(Modifier.fillMaxSize().onPreviewKeyEvent {
        if (it.type == KeyEventType.KeyDown && it.key == Key.Escape) {
            back()
            true
        } else false
    }, contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 720.dp).fillMaxSize().padding(horizontal = Gutter)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                TextButton(::back, Modifier.focusRequester(focus).testTag("episodesBack"), enabled = !saving) {
                    Text(stringResource(Res.string.server_up))
                }
                TextButton({ load(offsets) }, Modifier.testTag("episodesRefresh"), enabled = busy == null) {
                    Text(stringResource(Res.string.server_refresh))
                }
            }
            if (busy != null) LinearProgressIndicator(Modifier.fillMaxWidth())
            val notice = busy ?: failure
            if (notice != null) {
                Text(stringResource(notice), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = if (failure == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
            }
            val editable = current != null && current.submitted == null && !current.stale && busy == null
            LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag("episodesList"), state = list,
                contentPadding = PaddingValues(vertical = Gap), verticalArrangement = Arrangement.spacedBy(Gap)) {
                item {
                    Text(stringResource(Res.string.episodes_open), Modifier.semantics { heading() },
                        style = MaterialTheme.typography.headlineMedium)
                    ProfileLabel(profile)
                }
                if (current != null) {
                    val review = current.review
                    val page = review.page
                    item { EpisodeHeader(current, editable) }
                    items(page.items) { episode ->
                        EpisodeRow(episode, current, editable)
                    }
                }
                item {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                        if (offsets.size > 1) {
                            OutlinedButton({ load(offsets.dropLast(1)) }, Modifier.testTag("episodesPrevious"),
                                enabled = busy == null) { Text(stringResource(Res.string.episodes_previous)) }
                        }
                        current?.review?.page?.nextOffset?.let { next ->
                            OutlinedButton({ load(offsets + next) }, Modifier.testTag("episodesNext"),
                                enabled = busy == null) { Text(stringResource(Res.string.server_next)) }
                        }
                    }
                }
            }
            if (current != null && current.submitted == null && current.missing.isNotEmpty()) {
                Button({
                    val approved = current.selected
                    if (approved.isNotEmpty() && editable) {
                        run(Res.string.server_saving) {
                            current.submitted = manager.importEpisodes(profile, current.review, approved)
                        }
                    }
                }, Modifier.fillMaxWidth().padding(vertical = Gap).heightIn(min = 48.dp).testTag("episodesApply"),
                    enabled = editable && current.selected.isNotEmpty()) {
                    Text(stringResource(Res.string.episodes_apply, current.selected.size))
                }
            }
        }
    }
    discard?.let { proceed ->
        AlertDialog(
            onDismissRequest = { discard = null },
            text = { Text(stringResource(Res.string.episodes_discard)) },
            confirmButton = {
                Button({ discard = null; proceed() }, Modifier.testTag("episodesDiscard")) {
                    Text(stringResource(Res.string.server_discard))
                }
            },
            dismissButton = { TextButton({ discard = null }, Modifier.testTag("episodesKeep")) {
                Text(stringResource(Res.string.cancel_label))
            } },
        )
    }
}

@Composable
private fun EpisodeHeader(selection: EpisodeSelection, editable: Boolean) {
    val review = selection.review
    val page = review.page
    val end = page.nextOffset ?: (review.offset + page.items.size + page.skipped)
    val total = page.total
    val title = review.binding.title
    val range = when {
        end <= review.offset -> title
        total == null -> stringResource(Res.string.server_page, title, review.offset + 1, end)
        else -> stringResource(Res.string.server_page_total, title, review.offset + 1, end, total)
    }
    Column(verticalArrangement = Arrangement.spacedBy(Gap)) {
        Text(range, style = MaterialTheme.typography.titleMedium)
        if (review.binding.remoteTitle != title) Text(stringResource(Res.string.sync_title, review.binding.remoteTitle))
        if (page.skipped > 0) Text(stringResource(Res.string.episodes_skipped, page.skipped))
        if (page.items.isEmpty()) Text(stringResource(Res.string.episodes_empty))
        val count = selection.submitted
        if (count != null) {
            Text(stringResource(Res.string.episodes_added, count),
                Modifier.testTag("episodesResult").semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.primary)
        } else if (selection.missing.isNotEmpty()) {
            Text(stringResource(Res.string.episodes_hint))
            Text(stringResource(Res.string.episodes_history), style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                OutlinedButton({ selection.selected = selection.selected + selection.regular },
                    Modifier.testTag("episodesSelect"), enabled = editable && !selection.selected.containsAll(selection.regular)) {
                    Text(stringResource(Res.string.episodes_select))
                }
                TextButton({ selection.selected = emptySet() }, Modifier.testTag("episodesClear"),
                    enabled = editable && selection.selected.isNotEmpty()) { Text(stringResource(Res.string.episodes_clear)) }
            }
        }
    }
}

@Composable
private fun EpisodeRow(episode: RemoteEpisode, selection: EpisodeSelection, editable: Boolean) {
    val local = selection.existing[episode.season to episode.number]
    val selected = episode.id in selection.selected
    val heading = if (episode.season == 0) stringResource(Res.string.series_special_label, episode.number)
        else stringResource(Res.string.series_label, episode.season, episode.number)
    val remote = serverStatus(episode.played, null, episode.positionTicks)
    val enabled = editable && local == null && episode in selection.missing
    Surface(Modifier.fillMaxWidth(), shape = PanelShape,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.fillMaxWidth().testTag("episode-" + episode.id)
            .toggleable(selected, enabled = enabled, role = Role.Checkbox) { checked ->
                selection.selected = if (checked) selection.selected + episode.id else selection.selected - episode.id
            }.padding(Gap), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Gap)) {
            Checkbox(selected, onCheckedChange = null, enabled = enabled)
            Column(Modifier.weight(1f)) {
                Text(heading, style = MaterialTheme.typography.labelLarge)
                if (episode.title.isNotBlank()) Text(episode.title, style = MaterialTheme.typography.titleMedium)
                Text(stringResource(Res.string.server_remote, remote.ifBlank { stringResource(Res.string.sync_unknown) }))
                if (local != null) {
                    val status = serverStatus(local.watched, null, local.progressMinutes.toLong() * 600_000_000L)
                    Text(stringResource(Res.string.episodes_existing, status), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
