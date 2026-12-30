package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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

private object WatchedPage : NavigationEventInfo()

@Composable
internal fun WatchedPreviewScreen(manager: ServerManager, profile: ServerProfile, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    var revision by remember { mutableIntStateOf(0) }
    var preview by remember { mutableStateOf<WatchedPreview?>(null) }
    var result by remember { mutableStateOf<WatchedResult?>(null) }
    var failure by remember { mutableStateOf<StringResource?>(null) }
    var verified by remember { mutableStateOf<Int?>(null) }
    var saving by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }
    val omitted = remember(preview) { mutableStateMapOf<String, Unit>() }
    val current = preview
    val finished = result
    val message = failure
    val total = current?.items?.size ?: 0
    val selected = total - omitted.size

    LaunchedEffect(revision) {
        focus.requestFocus()
        try {
            preview = manager.previewWatched(profile)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            failure = when ((error as? ServerFailure)?.reason) {
                ServerError.BUSY -> Res.string.settings_busy
                ServerError.VAULT -> Res.string.settings_vault
                ServerError.AUTH -> Res.string.settings_auth
                ServerError.ACCOUNT -> Res.string.server_mismatch
                ServerError.FORBIDDEN -> Res.string.server_denied
                ServerError.OFFLINE -> Res.string.server_network_error
                else -> Res.string.sync_compare_failed
            }
        }
    }

    fun back() {
        if (confirming) confirming = false else if (!saving) onBack()
    }
    if (LocalNavigationEventDispatcherOwner.current != null) {
        NavigationBackHandler(state = rememberNavigationEventState(WatchedPage), onBackCompleted = ::back)
    }
    Box(Modifier.fillMaxSize().onPreviewKeyEvent {
        if (it.type == KeyEventType.KeyDown && it.key == Key.Escape) {
            back()
            true
        } else false
    }, contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 720.dp).fillMaxSize().padding(horizontal = Gutter),
            verticalArrangement = Arrangement.spacedBy(Gap)) {
            StitchTextButton(::back, Modifier.focusRequester(focus).testTag("watchedBack"), enabled = !saving) {
                Text(stringResource(Res.string.server_up))
            }
            if (current == null && message == null && finished == null) {
                BusyBar(Modifier.fillMaxWidth())
                Text(stringResource(if (saving) Res.string.settings_watched_saving else Res.string.sync_comparing),
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag("watchedList"),
                contentPadding = PaddingValues(vertical = Gap), verticalArrangement = Arrangement.spacedBy(Gap)) {
                item {
                    Text(stringResource(Res.string.settings_watched_start), Modifier.semantics { heading() },
                        style = MaterialTheme.typography.headlineMedium)
                    ProfileLabel(profile)
                }
                if (current != null && current.excluded.isNotEmpty()) item {
                    Column(Modifier.testTag("watchedExcluded").semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                        Text(stringResource(Res.string.watched_omissions), style = MaterialTheme.typography.titleSmall)
                        current.excluded.forEach { (reason, count) ->
                            Text(stringResource(reason.label(), count), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                when {
                    message != null -> item {
                        Text(stringResource(message), Modifier.testTag("watchedError").semantics { liveRegion = LiveRegionMode.Polite },
                            color = MaterialTheme.colorScheme.error)
                        verified?.let { count ->
                            Text(stringResource(Res.string.watched_verified_before_stop, count), Modifier.testTag("watchedVerified"))
                        }
                        StitchOutlinedButton({ failure = null; verified = null; revision++ }, Modifier.testTag("watchedRetry")) {
                            Text(stringResource(Res.string.settings_watched_start))
                        }
                    }
                    finished != null -> item {
                        Text(stringResource(Res.string.settings_watched_done, finished.applied, finished.skipped),
                            Modifier.testTag("watchedResult").semantics { liveRegion = LiveRegionMode.Polite })
                    }
                    current != null && total == 0 -> item {
                        Text(stringResource(Res.string.settings_watched_empty), Modifier.testTag("watchedEmpty"))
                    }
                    current != null -> {
                        item {
                            Text(stringResource(Res.string.settings_watched_total, total), Modifier.testTag("watchedTotal"),
                                style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(Res.string.settings_watched_hint))
                            StitchTextButton({
                                if (omitted.isEmpty()) current.items.forEach { omitted[it.id] = Unit } else omitted.clear()
                            }, Modifier.testTag("watchedSelectAll")) {
                                Text(stringResource(if (omitted.isEmpty()) Res.string.settings_watched_none else Res.string.settings_watched_all))
                            }
                        }
                        items(current.items, key = { it.id }) { item ->
                            val checked = item.id !in omitted
                            Surface(Modifier.fillMaxWidth(), shape = PanelShape,
                                color = if (checked) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer) {
                                Row(Modifier.testTag("watched-" + item.id).toggleable(checked, role = Role.Checkbox) {
                                    if (it) omitted.remove(item.id) else omitted[item.id] = Unit
                                }.padding(Gap), verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(Gap)) {
                                    StitchCheckbox(checked, onCheckedChange = null)
                                    Column(Modifier.weight(1f)) {
                                        Text(item.title, style = MaterialTheme.typography.titleMedium)
                                        Text(stringResource(if (item.direction == SyncDirection.PULL)
                                            Res.string.settings_watched_local else Res.string.settings_watched_server))
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (current != null && total > 0) {
                FlowRow(Modifier.padding(bottom = Gap), horizontalArrangement = Arrangement.spacedBy(Gap)) {
                    StitchTextButton(::back, Modifier.testTag("watchedSkipAll")) { Text(stringResource(Res.string.settings_watched_skip)) }
                    StitchButton({ confirming = true }, Modifier.testTag("watchedReview"), enabled = selected > 0) {
                        Text(stringResource(Res.string.settings_watched_review, selected))
                    }
                }
            }
        }
    }
    if (confirming && current != null) {
        val rows = current.items.filterNot { it.id in omitted }
        val push = rows.count { it.direction == SyncDirection.PUSH }
        StitchAlertDialog(
            scrollBody = false,
            onDismissRequest = { confirming = false },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Gap)) {
                    ProfileLabel(profile)
                    Text(stringResource(Res.string.settings_watched_summary, rows.size - push, push))
                    if (push > 0) {
                        Text(stringResource(Res.string.settings_watched_warning), Modifier.testTag("watchedWarning"),
                            color = MaterialTheme.colorScheme.error)
                        if (profile.kind == ServerKind.EMBY) {
                            Text(stringResource(Res.string.settings_watched_emby), Modifier.testTag("watchedEmby"))
                        }
                    }
                }
            },
            confirmButton = {
                StitchButton({
                    if (preview === current && confirming && !saving && rows.isNotEmpty()) {
                        // A partial or uncertain write must never be retried from the previous snapshot.
                        val ids = rows.mapTo(mutableSetOf()) { it.id }
                        confirming = false
                        preview = null
                        saving = true
                        scope.launch {
                            try {
                                result = manager.confirmWatched(profile, current, ids)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                verified = current.verifiedCount
                                failure = Res.string.settings_watched_uncertain
                            } finally {
                                saving = false
                            }
                        }
                    }
                }, Modifier.testTag("watchedConfirm")) { Text(stringResource(Res.string.settings_watched_apply, selected)) }
            },
            dismissButton = {
                StitchTextButton({ confirming = false }, Modifier.testTag("watchedCancel")) { Text(stringResource(Res.string.cancel_label)) }
            },
        )
    }
}

private fun WatchedExclusion.label(): StringResource = when (this) {
    WatchedExclusion.UNAVAILABLE -> Res.string.watched_unavailable
    WatchedExclusion.DENIED -> Res.string.watched_denied
    WatchedExclusion.UNSUPPORTED -> Res.string.watched_unsupported
    WatchedExclusion.CHANGED -> Res.string.watched_changed
    WatchedExclusion.UNMATCHED -> Res.string.watched_unmatched
    WatchedExclusion.UNKNOWN -> Res.string.watched_unknown
    WatchedExclusion.IN_PROGRESS -> Res.string.watched_protected
}
