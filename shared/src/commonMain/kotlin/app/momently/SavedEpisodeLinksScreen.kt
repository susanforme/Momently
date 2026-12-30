package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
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
import org.jetbrains.compose.resources.stringResource

private object SavedLinksPage : NavigationEventInfo()

@Composable
internal fun SavedEpisodeLinksScreen(
    manager: ServerManager,
    profile: ServerProfile,
    binding: ServerBinding,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val backFocus = remember { FocusRequester() }
    var revision by remember { mutableIntStateOf(0) }
    var preview by remember { mutableStateOf<SavedEpisodeLinks?>(null) }
    var pending by remember { mutableStateOf<EpisodeIdentity?>(null) }
    var saving by remember { mutableStateOf(false) }
    var removed by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val queryState = rememberTextFieldState()
    val query = queryState.text.toString()
    val current = preview

    fun back() {
        if (pending != null) pending = null else if (!saving) onBack()
    }

    if (LocalNavigationEventDispatcherOwner.current != null) {
        NavigationBackHandler(state = rememberNavigationEventState(SavedLinksPage), onBackCompleted = ::back)
    }
    LaunchedEffect(manager, profile, binding, revision) {
        backFocus.requestFocus()
        try {
            val result = manager.savedEpisodeLinks(profile, binding)
            check(result.binding == binding)
            preview = result
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
    }

    Box(Modifier.fillMaxSize().imePadding().onPreviewKeyEvent {
        if (it.type == KeyEventType.KeyDown && it.key == Key.Escape) {
            back()
            true
        } else false
    }, contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 720.dp).fillMaxSize().padding(horizontal = Gutter)) {
            StitchTextButton(::back, Modifier.focusRequester(backFocus).testTag("savedEpisodesBack"), enabled = !saving) {
                Text(stringResource(Res.string.server_up))
            }
            if (current == null && !failed) BusyBar(Modifier.fillMaxWidth())
            LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("savedEpisodesList"),
                contentPadding = PaddingValues(vertical = Gap), verticalArrangement = Arrangement.spacedBy(Gap)) {
                item {
                    Text(stringResource(Res.string.saved_episodes_open), Modifier.semantics { heading() },
                        style = MaterialTheme.typography.headlineMedium)
                    ProfileLabel(profile)
                    Text(binding.title, style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(Res.string.saved_episodes_scope))
                }
                if (removed) item {
                    Text(stringResource(Res.string.episode_unlink_done),
                        Modifier.testTag("savedEpisodeRemoved").semantics { liveRegion = LiveRegionMode.Polite })
                }
                if (failed) item {
                    Text(stringResource(Res.string.saved_episodes_failed),
                        Modifier.testTag("savedEpisodesError").semantics { liveRegion = LiveRegionMode.Polite },
                        color = MaterialTheme.colorScheme.error)
                    StitchOutlinedButton({ failed = false; revision++ }, Modifier.testTag("savedEpisodesRetry")) {
                        Text(stringResource(Res.string.server_refresh))
                    }
                }
                if (current != null) {
                    if (current.rows.isEmpty()) item {
                        Text(stringResource(Res.string.saved_episodes_empty), Modifier.testTag("savedEpisodesEmpty"))
                    } else {
                        item {
                            StitchSearch(queryState, stringResource(Res.string.saved_episodes_find),
                                Modifier.fillMaxWidth().testTag("savedEpisodesQuery"))
                        }
                        val term = query.trim()
                        val filtered = current.rows.filter { row ->
                            row.title.contains(term, true) || row.remoteTitle.orEmpty().contains(term, true) ||
                                row.remoteId.orEmpty().contains(term, true)
                        }
                        if (filtered.isEmpty()) item { Text(stringResource(Res.string.sync_no_matches)) }
                        items(filtered, key = { it.localId }) { row ->
                            SettingsPanel(Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(Gap), verticalArrangement = Arrangement.spacedBy(Gap)) {
                                    SavedEpisodeSummary(row)
                                    StitchTextButton({ pending = row }, Modifier.testTag("savedEpisodeRemove-" + row.localId)) {
                                        Text(stringResource(Res.string.episode_unlink_review))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    val target = pending
    if (target != null && current != null) {
        StitchAlertDialog(
            scrollBody = false,
            onDismissRequest = { pending = null },
            title = { Text(stringResource(Res.string.episode_unlink_review)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Gap)) {
                    ProfileLabel(profile)
                    Text(binding.title, style = MaterialTheme.typography.titleMedium)
                    SavedEpisodeSummary(target)
                    Text(stringResource(Res.string.episode_unlink_effect))
                }
            },
            confirmButton = {
                StitchButton({
                    if (pending === target && current === preview && !saving) {
                        pending = null
                        preview = null
                        saving = true
                        removed = false
                        scope.launch {
                            try {
                                manager.unlinkSavedEpisode(profile, current, target.localId)
                                removed = true
                                revision++
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                failed = true
                            } finally {
                                saving = false
                            }
                        }
                    }
                }, Modifier.testTag("savedEpisodeConfirm")) { Text(stringResource(Res.string.episode_unlink_review)) }
            },
            dismissButton = {
                StitchTextButton({ pending = null }, Modifier.testTag("savedEpisodeCancel")) { Text(stringResource(Res.string.cancel_label)) }
            },
        )
    }
}

@Composable
private fun SavedEpisodeSummary(row: EpisodeIdentity) {
    val slot = if (row.local.season == 0) stringResource(Res.string.series_special_label, row.local.number)
        else stringResource(Res.string.series_label, row.local.season, row.local.number)
    val local = row.title.ifBlank { stringResource(Res.string.episode_link_untitled) }
    Text(slot + " · " + local, style = MaterialTheme.typography.titleMedium)
    Text(stringResource(Res.string.saved_episodes_remote, row.remoteTitle.orEmpty(), row.remoteId.orEmpty()))
}
