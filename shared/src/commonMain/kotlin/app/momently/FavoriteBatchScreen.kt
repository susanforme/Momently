package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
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
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

private object BatchPage : NavigationEventInfo()

@Composable
internal fun FavoriteBatchScreen(batch: FavoriteBatch, online: Boolean, onBack: () -> Unit) = key(batch) {
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val writing = batch.stage == FavoriteStage.Writing
    fun back() {
        when {
            batch.pending -> batch.dismiss()
            writing -> batch.stop()
            else -> onBack()
        }
    }
    if (LocalNavigationEventDispatcherOwner.current != null) {
        NavigationBackHandler(state = rememberNavigationEventState(BatchPage), onBackCompleted = ::back)
    }
    // Only constructed by the explicit check action. Navigating away cancels a read.
    LaunchedEffect(batch) {
        focus.requestFocus()
        if (online) batch.scan() else batch.disconnected()
    }
    LaunchedEffect(online) { if (!online) batch.disconnected() }
    Box(Modifier.fillMaxSize().onPreviewKeyEvent {
        if (it.type == KeyEventType.KeyDown && it.key == Key.Escape) {
            back()
            true
        } else false
    }, contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 720.dp).fillMaxSize().padding(horizontal = Gutter),
            verticalArrangement = Arrangement.spacedBy(Gap)) {
            TextButton(::back, Modifier.focusRequester(focus).testTag("batchBack"),
                enabled = !writing || !batch.stopRequested) {
                Text(stringResource(if (writing) Res.string.batch_favorite_stop else Res.string.server_up))
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag("batchList"),
                verticalArrangement = Arrangement.spacedBy(Gap), contentPadding = PaddingValues(bottom = Gap)) {
                item {
                    Text(stringResource(Res.string.batch_favorite_title), Modifier.semantics { heading() },
                        style = MaterialTheme.typography.headlineSmall)
                    ProfileLabel(batch.profile)
                }
                item { BatchStatus(batch) }
                if (batch.stage == FavoriteStage.Review) {
                    items(batch.differences, key = { it.binding.remoteId }) { review ->
                        FavoriteChoice(batch, review)
                    }
                }
            }
            if (batch.stage == FavoriteStage.Review && batch.differences.isNotEmpty()) {
                Button(batch::ask, Modifier.fillMaxWidth().padding(bottom = Gap).testTag("batchReview"),
                    enabled = online && batch.count > 0) {
                    Text(stringResource(Res.string.batch_favorite_review, batch.count))
                }
            }
        }
    }
    if (batch.pending && online) {
        AlertDialog(
            onDismissRequest = batch::dismiss,
            title = { Text(stringResource(Res.string.batch_favorite_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Gap)) {
                    ProfileLabel(batch.profile)
                    Text(stringResource(Res.string.batch_favorite_summary,
                        batch.count - batch.pushes, batch.pushes, batch.differences.size - batch.count))
                    Text(stringResource(Res.string.sync_scope))
                    Text(stringResource(Res.string.batch_favorite_consent))
                    if (batch.pushes > 0 && batch.profile.kind == ServerKind.EMBY) {
                        Text(stringResource(Res.string.sync_emby_warning), Modifier.testTag("batchEmbyWarning"),
                            color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                Button({
                    scope.launch(start = CoroutineStart.UNDISPATCHED) { batch.confirm() }
                }, Modifier.testTag("batchConfirm")) {
                    Text(stringResource(Res.string.batch_favorite_apply, batch.count))
                }
            },
            dismissButton = {
                TextButton(batch::dismiss, Modifier.testTag("batchCancel")) {
                    Text(stringResource(Res.string.cancel_label))
                }
            },
        )
    }
}

@Composable
private fun BatchStatus(batch: FavoriteBatch) {
    Column(Modifier.fillMaxWidth().testTag("batchStatus").semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(Gap)) {
        when (batch.stage) {
            FavoriteStage.Ready, FavoriteStage.Reading -> {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(stringResource(Res.string.batch_favorite_scanning, batch.checked, batch.total))
            }
            FavoriteStage.Review -> {
                if (batch.differences.isEmpty()) Text(stringResource(Res.string.batch_favorite_equal, batch.total))
                else Text(stringResource(Res.string.batch_favorite_differences, batch.total, batch.differences.size))
            }
            FavoriteStage.Writing -> {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(stringResource(Res.string.batch_favorite_writing, batch.applied, batch.count))
                if (batch.stopRequested) Text(stringResource(Res.string.batch_favorite_stopping))
            }
            FavoriteStage.Complete -> Text(stringResource(Res.string.batch_favorite_done,
                batch.applied, batch.differences.size - batch.applied), Modifier.testTag("batchDone"))
            FavoriteStage.Stopped, FavoriteStage.Failed -> {
                val message = when {
                    batch.uncertain -> Res.string.sync_uncertain
                    batch.stage == FavoriteStage.Stopped -> null
                    else -> when (batch.failure) {
                        ServerError.AUTH -> Res.string.server_expired
                        ServerError.FORBIDDEN -> Res.string.server_denied
                        ServerError.STALE -> Res.string.sync_stale
                        ServerError.OFFLINE -> Res.string.server_network_error
                        ServerError.ACCOUNT -> Res.string.server_mismatch
                        ServerError.BUSY -> Res.string.settings_busy
                        ServerError.UNSUPPORTED -> Res.string.server_unsupported
                        else -> Res.string.sync_compare_failed
                    }
                }
                if (message != null) Text(stringResource(message), color = MaterialTheme.colorScheme.error)
                Text(stringResource(Res.string.batch_favorite_stopped, batch.applied), Modifier.testTag("batchStopped"))
            }
        }
        batch.current?.let { BindingTitle(it) }
    }
}

@Composable
private fun FavoriteChoice(batch: FavoriteBatch, review: FavoriteReview) {
    val row = review.binding
    SettingsPanel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Gutter), verticalArrangement = Arrangement.spacedBy(Gap)) {
            BindingTitle(row)
            Text(stringResource(Res.string.sync_local, serverStatus(null, row.localFavorite, null)))
            Text(stringResource(Res.string.server_remote, serverStatus(null, review.remoteFavorite, null)))
            Column(Modifier.selectableGroup()) {
                for (direction in listOf(null, SyncDirection.PULL, SyncDirection.PUSH)) {
                    val active = batch.direction(review) == direction
                    val label = when (direction) {
                        null -> Res.string.server_skip
                        SyncDirection.PULL -> Res.string.sync_pull
                        SyncDirection.PUSH -> Res.string.sync_push
                    }
                    val tag = "batch-" + (direction?.name ?: "SKIP") + "-" + row.remoteId
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag)
                        .selectable(active, role = Role.RadioButton) { batch.choose(review, direction) },
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Gap)) {
                        RadioButton(active, onClick = null)
                        Text(stringResource(label))
                    }
                }
            }
        }
    }
}
