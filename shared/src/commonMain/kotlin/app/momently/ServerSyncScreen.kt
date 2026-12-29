package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private object SyncPage : NavigationEventInfo()

private sealed class Change(val binding: ServerBinding, val label: StringResource) {
    class Unlink(binding: ServerBinding) : Change(binding, Res.string.sync_unlink)
    class Favorite(val review: FavoriteReview, val direction: SyncDirection) : Change(
        review.binding, if (direction == SyncDirection.PULL) Res.string.sync_pull else Res.string.sync_push,
    )
}

private class SyncFlow(
    private val manager: ServerManager,
    private val profile: ServerProfile,
    private val scope: CoroutineScope,
) {
    var rows by mutableStateOf<List<ServerBinding>?>(null)
    var review by mutableStateOf<FavoriteReview?>(null)
    var pending by mutableStateOf<Change?>(null)
    var progress by mutableStateOf<StringResource?>(null)
    var notice by mutableStateOf<StringResource?>(null)
    var error by mutableStateOf<StringResource?>(null)
    val idle get() = progress == null

    private suspend fun load() {
        rows = null
        rows = manager.bindings(profile).also { all -> check(all.all { it.profileId == profile.id }) }
    }

    private fun run(label: StringResource, block: suspend () -> Unit) {
        if (!idle) return
        progress = label
        error = null
        notice = null
        scope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = when {
                    rows == null -> Res.string.sync_load_failed
                    label == Res.string.sync_pushing -> Res.string.sync_uncertain
                    else -> when ((failure as? ServerFailure)?.reason) {
                        ServerError.AUTH -> Res.string.server_expired
                        ServerError.OFFLINE -> Res.string.server_network_error
                        ServerError.FORBIDDEN -> Res.string.server_denied
                        ServerError.ACCOUNT -> Res.string.server_mismatch
                        ServerError.STALE -> Res.string.sync_stale
                        ServerError.UNSUPPORTED -> Res.string.server_unsupported
                        else -> if (label == Res.string.sync_comparing) Res.string.sync_compare_failed else Res.string.server_storage_error
                    }
                }
            } finally {
                progress = null
            }
        }
    }

    fun refresh() = run(Res.string.server_loading) { load() }

    fun compare(row: ServerBinding) = run(Res.string.sync_comparing) {
        val fresh = manager.compare(profile, row)
        if (fresh.binding != row) throw ServerFailure(ServerError.STALE)
        review = fresh
    }

    fun confirm(change: Change) {
        if (pending !== change || !idle) return
        pending = null
        // Consume the review before dispatch. Even an uncertain write requires a new online check.
        review = null
        val push = change is Change.Favorite && change.direction == SyncDirection.PUSH
        run(if (push) Res.string.sync_pushing else Res.string.server_saving) {
            when (change) {
                is Change.Unlink -> {
                    manager.unlink(profile, change.binding)
                    notice = Res.string.sync_unlinked
                }
                is Change.Favorite -> {
                    manager.syncFavorite(profile, change.review, change.direction)
                    notice = if (push) Res.string.sync_push_ok else Res.string.sync_pull_ok
                }
            }
            load()
        }
    }
}

@Composable
internal fun ServerSyncScreen(manager: ServerManager, profile: ServerProfile, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val flow = remember(manager, profile) { SyncFlow(manager, profile, scope) }
    val connected by manager.connected.collectAsState(emptySet())
    val online = profile.id in connected
    val backFocus = remember { FocusRequester() }
    var query by remember(flow) { mutableStateOf("") }
    val review = flow.review
    fun back() {
        when {
            !flow.idle -> return
            flow.pending != null -> flow.pending = null
            review != null -> flow.review = null
            else -> onBack()
        }
    }
    if (LocalNavigationEventDispatcherOwner.current != null) {
        NavigationBackHandler(state = rememberNavigationEventState(SyncPage), onBackCompleted = ::back)
    }
    LaunchedEffect(flow) { flow.refresh() }
    LaunchedEffect(review, flow.idle) { if (flow.idle) backFocus.requestFocus() }
    Box(Modifier.fillMaxSize().imePadding().onPreviewKeyEvent {
        if (it.type == KeyEventType.KeyDown && it.key == Key.Escape) {
            back()
            true
        } else false
    }, contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 720.dp).fillMaxSize().padding(horizontal = Gutter),
            verticalArrangement = Arrangement.spacedBy(Gap)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(::back, Modifier.focusRequester(backFocus).testTag("syncBack"), enabled = flow.idle) {
                    Text(stringResource(Res.string.server_up))
                }
                if (review == null) {
                    TextButton(flow::refresh, Modifier.testTag("syncRefresh"), enabled = flow.idle) {
                        Text(stringResource(Res.string.server_refresh))
                    }
                }
            }
            (flow.progress ?: flow.error ?: flow.notice)?.let { message ->
                Text(stringResource(message), Modifier.testTag("syncNotice").semantics { liveRegion = LiveRegionMode.Polite },
                    color = if (flow.error == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
            }
            if (!flow.idle) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (review == null) {
                val rows = flow.rows
                val filtered = remember(rows, query) {
                    val term = query.trim()
                    rows.orEmpty().filter { it.title.contains(term, true) || it.remoteTitle.contains(term, true) }
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = Gutter),
                    verticalArrangement = Arrangement.spacedBy(Gap)) {
                    item {
                        Text(stringResource(Res.string.server_sync), Modifier.semantics { heading() },
                            style = MaterialTheme.typography.headlineMedium)
                        ProfileLabel(profile)
                    }
                    if (!online) item { Text(stringResource(Res.string.sync_offline)) }
                    if (rows != null && rows.isEmpty()) item {
                        Text(stringResource(Res.string.sync_empty), Modifier.testTag("syncEmpty"))
                    }
                    if (!rows.isNullOrEmpty()) {
                        item {
                            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().testTag("syncQuery"),
                                singleLine = true, label = { Text(stringResource(Res.string.sync_query)) })
                        }
                        if (filtered.isEmpty()) item { Text(stringResource(Res.string.sync_no_matches)) }
                        items(filtered) { row ->
                            Surface(Modifier.fillMaxWidth(), shape = PanelShape, color = MaterialTheme.colorScheme.surfaceContainer) {
                                Column(Modifier.padding(Gutter), verticalArrangement = Arrangement.spacedBy(Gap)) {
                                    BindingTitle(row)
                                    Text(stringResource(Res.string.sync_local, favorite(row.localFavorite)))
                                    val saved = serverStatus(row.played, row.remoteFavorite, row.positionTicks)
                                    Text(stringResource(Res.string.sync_snapshot, saved.ifBlank { stringResource(Res.string.sync_unknown) }),
                                        style = MaterialTheme.typography.bodySmall)
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                                        OutlinedButton({ flow.compare(row) }, Modifier.testTag("syncCompare-" + row.remoteId),
                                            enabled = online && flow.idle) { Text(stringResource(Res.string.sync_compare)) }
                                        TextButton({ flow.pending = Change.Unlink(row) }, Modifier.testTag("syncUnlink-" + row.remoteId),
                                            enabled = flow.idle) { Text(stringResource(Res.string.sync_unlink)) }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = Gutter),
                    verticalArrangement = Arrangement.spacedBy(Gap)) {
                    Text(stringResource(Res.string.sync_review), Modifier.semantics { heading() },
                        style = MaterialTheme.typography.headlineMedium)
                    ProfileLabel(profile)
                    BindingTitle(review.binding)
                    Text(stringResource(Res.string.sync_local, favorite(review.binding.localFavorite)))
                    Text(stringResource(Res.string.server_remote, serverStatus(review.played, review.remoteFavorite, review.positionTicks)))
                    if (review.remoteFavorite == review.binding.localFavorite) {
                        Text(stringResource(Res.string.sync_equal))
                    } else {
                        Text(stringResource(Res.string.sync_scope))
                        Button({ flow.pending = Change.Favorite(review, SyncDirection.PULL) },
                            Modifier.testTag("syncPull"), enabled = online && flow.idle) { Text(stringResource(Res.string.sync_pull)) }
                        OutlinedButton({ flow.pending = Change.Favorite(review, SyncDirection.PUSH) },
                            Modifier.testTag("syncPush"), enabled = online && flow.idle) { Text(stringResource(Res.string.sync_push)) }
                    }
                    if (!online) Text(stringResource(Res.string.sync_offline))
                }
            }
        }
    }
    flow.pending?.let { change ->
        fun cancel() { flow.pending = null }
        AlertDialog(
            onDismissRequest = ::cancel,
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Gap)) {
                    ProfileLabel(profile)
                    BindingTitle(change.binding)
                    val message = when (change) {
                        is Change.Unlink -> stringResource(Res.string.sync_unlink_prompt)
                        is Change.Favorite -> {
                            val local = favorite(change.binding.localFavorite)
                            val remote = favorite(change.review.remoteFavorite)
                            if (change.direction == SyncDirection.PULL) stringResource(Res.string.sync_pull_prompt, local, remote)
                            else stringResource(Res.string.sync_push_prompt, remote, local)
                        }
                    }
                    Text(message)
                }
            },
            confirmButton = {
                Button({ flow.confirm(change) }, Modifier.testTag("syncConfirm"), enabled = online || change is Change.Unlink) {
                    Text(stringResource(change.label))
                }
            },
            dismissButton = { TextButton(::cancel) { Text(stringResource(Res.string.cancel_label)) } },
        )
    }
}

@Composable
private fun BindingTitle(row: ServerBinding) {
    val kind = stringResource(if (row.ref.kind == MediaKind.MOVIE) Res.string.server_movie else Res.string.server_series)
    Text(kind + " · " + row.title, style = MaterialTheme.typography.titleMedium)
    Text(stringResource(Res.string.sync_title, row.remoteTitle) + " · " + row.remoteId,
        style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun favorite(value: Boolean) = stringResource(
    if (value) Res.string.server_status_favorite else Res.string.server_status_not_favorite,
)
