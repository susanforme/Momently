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
internal fun BatchActions(
    profile: ServerProfile, rows: List<ServerBinding>, enabled: Boolean, open: (ReviewField) -> Unit,
) {
    val movies = remember(rows) { rows.count { ReviewField.Position.accepts(it.ref.kind) } }
    val ratings = remember(rows, profile.kind) {
        if (profile.kind == ServerKind.JELLYFIN) rows.count { ReviewField.Rating.accepts(it.ref.kind) } else 0
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
        StitchTextButton({ open(ReviewField.Favorite) }, Modifier.testTag("batchFavorites"), enabled = enabled) {
            Text(stringResource(Res.string.batch_favorite_check, rows.size))
        }
        if (movies > 0 || ratings > 0) {
            var expanded by remember(rows, profile, enabled) { mutableStateOf(false) }
            Box {
                StitchTextButton({ expanded = true }, Modifier.testTag("batchMovieMenu"), enabled = enabled) {
                    Text(stringResource(Res.string.batch_movie_fields))
                    StitchIcon(Glyph.More, Modifier.padding(start = 4.dp))
                }
                StitchMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    if (movies > 0) StitchMenuItem(
                        text = { Text(stringResource(Res.string.batch_positions, movies)) },
                        onClick = { expanded = false; open(ReviewField.Position) },
                        modifier = Modifier.testTag("batchPositions"),
                    )
                    if (ratings > 0) StitchMenuItem(
                        text = { Text(stringResource(Res.string.batch_ratings, ratings)) },
                        onClick = { expanded = false; open(ReviewField.Rating) },
                        modifier = Modifier.testTag("batchRatings"),
                    )
                }
            }
        }
    }
}

private val ReviewField.title get() = when (this) {
    ReviewField.Favorite -> Res.string.batch_favorite_title
    ReviewField.Position -> Res.string.batch_position_title
    ReviewField.Rating -> Res.string.batch_rating_title
}

private val ReviewField.scope get() = when (this) {
    ReviewField.Favorite -> Res.string.sync_scope
    ReviewField.Position -> Res.string.batch_position_scope
    ReviewField.Rating -> Res.string.batch_rating_scope
}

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
            StitchTextButton(::back, Modifier.focusRequester(focus).testTag("batchBack"),
                enabled = !writing || !batch.stopRequested) {
                Text(stringResource(if (writing) Res.string.batch_favorite_stop else Res.string.server_up))
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag("batchList"),
                verticalArrangement = Arrangement.spacedBy(Gap), contentPadding = PaddingValues(bottom = Gap)) {
                item {
                    Text(stringResource(batch.field.title), Modifier.semantics { heading() },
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
                StitchButton(batch::ask, Modifier.fillMaxWidth().padding(bottom = Gap).testTag("batchReview"),
                    enabled = online && batch.count > 0) {
                    Text(stringResource(Res.string.batch_favorite_review, batch.count))
                }
            }
        }
    }
    if (batch.pending && online) {
        StitchAlertDialog(
            scrollBody = false,
            onDismissRequest = batch::dismiss,
            title = { Text(stringResource(batch.field.title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Gap)) {
                    ProfileLabel(batch.profile)
                    Text(stringResource(Res.string.batch_favorite_summary,
                        batch.count - batch.pushes, batch.pushes, batch.differences.size - batch.count))
                    Text(stringResource(batch.field.scope))
                    if (batch.field == ReviewField.Rating && batch.pushes > 0) {
                        Text(stringResource(Res.string.comparison_rating_warning), Modifier.testTag("batchRatingWarning"),
                            color = MaterialTheme.colorScheme.error)
                    }
                    if (batch.field == ReviewField.Position) {
                        val clear = batch.differences.count { batch.risk(it) == PositionRisk.Clear }
                        val rewind = batch.differences.count { batch.risk(it) == PositionRisk.Rewind }
                        if (clear + rewind > 0) Text(stringResource(Res.string.batch_position_warning, clear, rewind),
                            Modifier.testTag("batchPositionWarning"), color = MaterialTheme.colorScheme.error)
                    }
                    Text(stringResource(Res.string.batch_favorite_consent))
                    if (batch.pushes > 0 && batch.profile.kind == ServerKind.EMBY) {
                        Text(stringResource(Res.string.sync_emby_warning), Modifier.testTag("batchEmbyWarning"),
                            color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                StitchButton({
                    scope.launch(start = CoroutineStart.UNDISPATCHED) { batch.confirm() }
                }, Modifier.testTag("batchConfirm")) {
                    Text(stringResource(Res.string.batch_favorite_apply, batch.count))
                }
            },
            dismissButton = {
                StitchTextButton(batch::dismiss, Modifier.testTag("batchCancel")) {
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
                BusyBar(Modifier.fillMaxWidth())
                Text(stringResource(Res.string.batch_favorite_scanning, batch.checked, batch.total))
            }
            FavoriteStage.Review -> {
                if (batch.ignored > 0) Text(stringResource(Res.string.batch_playback_ignored, batch.ignored))
                if (!batch.canPush) Text(stringResource(Res.string.batch_emby_positions))
                if (batch.differences.isNotEmpty()) {
                    Text(stringResource(Res.string.batch_favorite_differences, batch.total, batch.differences.size))
                } else if (batch.field == ReviewField.Favorite) {
                    Text(stringResource(Res.string.batch_favorite_equal, batch.total))
                } else Text(stringResource(Res.string.batch_playback_none))
            }
            FavoriteStage.Writing -> {
                BusyBar(Modifier.fillMaxWidth())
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
                        ServerError.ITEM_UNAVAILABLE -> Res.string.link_unavailable_batch
                        ServerError.OFFLINE -> Res.string.server_network_error
                        ServerError.ACCOUNT -> Res.string.server_mismatch
                        ServerError.BUSY -> Res.string.settings_busy
                        ServerError.UNSUPPORTED -> Res.string.server_unsupported
                        else -> Res.string.sync_compare_failed
                    }
                }
                if (message != null) Text(stringResource(message), color = MaterialTheme.colorScheme.error)
                val stopped = if (batch.field == ReviewField.Favorite) Res.string.batch_favorite_stopped
                    else Res.string.batch_playback_stopped
                Text(stringResource(stopped, batch.applied), Modifier.testTag("batchStopped"))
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
            @Composable
            fun display(local: Boolean) = when (batch.field) {
                ReviewField.Favorite -> serverStatus(null, if (local) row.localFavorite else review.remoteFavorite, null)
                ReviewField.Position -> comparisonTime(checkNotNull(if (local) row.localPositionTicks else review.positionTicks))
                ReviewField.Rating -> ratingText(checkNotNull(if (local) row.localRating else review.remoteRating)) + " / 10"
            }
            Text(stringResource(Res.string.sync_local, display(true)))
            Text(stringResource(Res.string.server_remote, display(false)))
            val warning = when (batch.risk(review)) {
                PositionRisk.Clear -> Res.string.comparison_clear
                PositionRisk.Rewind -> Res.string.comparison_rewind
                null -> if (batch.field == ReviewField.Rating && batch.direction(review) == SyncDirection.PUSH) {
                    Res.string.comparison_rating_warning
                } else null
            }
            if (warning != null) Text(stringResource(warning), Modifier.testTag("batchRisk-" + row.remoteId),
                color = MaterialTheme.colorScheme.error)
            Column(Modifier.selectableGroup()) {
                for (direction in listOf(null, SyncDirection.PULL, SyncDirection.PUSH)) {
                    if (!batch.canPush && direction == SyncDirection.PUSH) continue
                    val active = batch.direction(review) == direction
                    val label = when (direction) {
                        null -> Res.string.server_skip
                        SyncDirection.PULL -> when (batch.field) {
                            ReviewField.Favorite -> Res.string.sync_pull
                            ReviewField.Position -> Res.string.comparison_position_pull
                            ReviewField.Rating -> Res.string.comparison_rating_pull
                        }
                        SyncDirection.PUSH -> when (batch.field) {
                            ReviewField.Favorite -> Res.string.sync_push
                            ReviewField.Position -> Res.string.comparison_position_push
                            ReviewField.Rating -> Res.string.comparison_rating_push
                        }
                    }
                    val tag = "batch-" + (direction?.name ?: "SKIP") + "-" + row.remoteId
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag)
                        .selectable(active, role = Role.RadioButton) { batch.choose(review, direction) },
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Gap)) {
                        StitchRadioButton(active, onClick = null)
                        Text(stringResource(label))
                    }
                }
            }
        }
    }
}
