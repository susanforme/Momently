package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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

private object EpisodeImportPage : NavigationEventInfo()

private class EpisodeSelection(val review: EpisodeReview) {
    var expanded by mutableStateOf(false)
    val existing = review.existing.associateBy { it.season to it.number }
    private val safe = review.page.items.filterNot { it.id in review.identityConflicts }
    val missing = safe.filter { it.season >= 0 && it.number > 0 && (it.season to it.number) !in existing }
    private val linked = safe.filter { review.identityFor(it)?.matches(it) == true }
    val differences = linked.mapNotNull { episode ->
        val local = existing[episode.season to episode.number] ?: return@mapNotNull null
        if (episode.differsFrom(local)) episode to local else null
    }
    val unknown = linked.count { it.positionTicks == null }
    val hasLinked = linked.isNotEmpty()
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
    var positionsOnly by remember { mutableStateOf(false) }
    // Keep a skip only while both sides of this specific difference remain unchanged.
    var skipped by remember(offsets) { mutableStateOf(emptySet<Pair<RemoteEpisode, LocalEpisode>>()) }
    var busy by remember { mutableStateOf<StringResource?>(null) }
    var failure by remember { mutableStateOf<StringResource?>(null) }
    var discard by remember { mutableStateOf<(() -> Unit)?>(null) }
    var pending by remember { mutableStateOf<EpisodeChange?>(null) }
    var relation by remember { mutableStateOf<RemoteEpisode?>(null) }
    var success by remember { mutableStateOf<StringResource?>(null) }
    val current = selection
    val saving = busy == Res.string.server_saving || busy == Res.string.sync_pushing

    fun run(label: StringResource, block: suspend () -> Unit) {
        if (busy != null) return
        busy = label
        failure = null
        success = null
        scope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (label != Res.string.server_loading) current?.stale = true
                failure = if (success != null) Res.string.episodes_refresh_failed
                else if (label == Res.string.sync_pushing) Res.string.sync_uncertain
                else when ((error as? ServerFailure)?.reason) {
                    ServerError.BUSY -> Res.string.settings_busy
                    ServerError.VAULT -> Res.string.settings_vault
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

    suspend fun readPage(offset: Int) {
        val result = manager.episodes(profile, binding, offset)
        if (result.binding != binding || result.offset != offset) throw ServerFailure(ServerError.STALE)
        selection = EpisodeSelection(result)
    }

    fun load(path: List<Int>) {
        leave {
            offsets = path
            selection = null
            run(Res.string.server_loading) {
                readPage(path.last())
            }
        }
    }

    fun back() {
        when {
            relation != null -> relation = null
            pending != null -> pending = null
            discard != null -> discard = null
            else -> leave(onBack)
        }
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
                StitchTextButton(::back, Modifier.focusRequester(focus).testTag("episodesBack"), enabled = !saving) {
                    Text(stringResource(Res.string.server_up))
                }
                StitchTextButton({ load(offsets) }, Modifier.testTag("episodesRefresh"), enabled = busy == null) {
                    Text(stringResource(Res.string.server_refresh))
                }
            }
            if (busy != null) BusyBar(Modifier.fillMaxWidth())
            val notice = busy ?: failure ?: success
            if (notice != null) {
                Text(stringResource(notice), Modifier.testTag("episodesNotice").semantics { liveRegion = LiveRegionMode.Polite },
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
                    val differences = current.differences.filterNot { it in skipped }
                    item {
                        EpisodeHeader(current, editable, positionsOnly)
                        if (current.submitted == null && (positionsOnly || current.differences.isNotEmpty() || current.unknown > 0)) {
                            StitchChoice(
                                selected = positionsOnly,
                                onClick = { positionsOnly = !positionsOnly; skipped = emptySet() },
                                label = { Text(stringResource(Res.string.episode_review_positions, differences.size)) },
                                modifier = Modifier.testTag("episodesPositions"),
                                enabled = busy == null && current.selected.isEmpty(),
                            )
                        }
                    }
                    if (positionsOnly) {
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(Gap)) {
                                Text(stringResource(Res.string.episode_review_summary, differences.size, current.unknown),
                                    Modifier.testTag("episodesPositionSummary").semantics { liveRegion = LiveRegionMode.Polite })
                                if (profile.kind == ServerKind.EMBY && !current.review.embyPositionWrite) Text(stringResource(Res.string.batch_emby_positions))
                                val skippedCount = current.differences.size - differences.size
                                if (skippedCount > 0) {
                                    StitchTextButton({ skipped = emptySet() }, Modifier.testTag("episodesRestoreSkipped"), enabled = !saving) {
                                        Text(stringResource(Res.string.episode_review_skipped, skippedCount))
                                    }
                                }
                            }
                        }
                        items(differences, key = { it.first.id }) { pair ->
                            PositionReviewRow(pair.first, pair.second, profile.kind, editable, current.review.embyPositionWrite,
                                onSkip = { skipped = skipped + pair }, onChange = { pending = it })
                        }
                    } else {
                        items(page.items) { episode ->
                            EpisodeRow(episode, current, editable, profile.kind, onLink = { relation = episode }) { pending = it }
                        }
                    }
                }
                item {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                        if (offsets.size > 1) {
                            StitchOutlinedButton({ load(offsets.dropLast(1)) }, Modifier.testTag("episodesPrevious"),
                                enabled = busy == null) { Text(stringResource(Res.string.episodes_previous)) }
                        }
                        current?.review?.page?.nextOffset?.let { next ->
                            StitchOutlinedButton({ load(offsets + next) }, Modifier.testTag("episodesNext"),
                                enabled = busy == null) { Text(stringResource(Res.string.server_next)) }
                        }
                    }
                }
            }
            if (!positionsOnly && current != null && current.submitted == null && current.missing.isNotEmpty()) {
                StitchButton({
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
    relation?.let { episode ->
        val target = current?.review?.identityFor(episode)
        if (current != null && target != null) {
            EpisodeLinkDialog(profile, binding, episode, target, onDismiss = { relation = null }) {
                if (relation == episode && busy == null && !current.stale && current.selected.isEmpty()) {
                    relation = null
                    run(Res.string.server_saving) {
                        current.stale = true
                        val link = target.remoteId == null
                        manager.setEpisodeLink(profile, current.review, episode.id, link)
                        success = if (link) Res.string.episode_link_done else Res.string.episode_unlink_done
                        readPage(current.review.offset)
                    }
                }
            }
        }
    }
    pending?.let { change ->
        if (current != null) {
            EpisodeConfirm(profile, binding, change, onCancel = { pending = null }) {
                if (pending === change && busy == null && !current.stale && current.selected.isEmpty()) {
                    pending = null
                    val push = change.direction == SyncDirection.PUSH
                    run(if (push) Res.string.sync_pushing else Res.string.server_saving) {
                        current.stale = true
                        manager.syncEpisode(profile, current.review, change.remote.id, change.field, change.direction)
                        success = if (push) Res.string.episodes_sent else Res.string.comparison_updated
                        readPage(current.review.offset)
                    }
                }
            }
        }
    }
    discard?.let { proceed ->
        StitchAlertDialog(
            onDismissRequest = { discard = null },
            text = { Text(stringResource(Res.string.episodes_discard)) },
            confirmButton = {
                StitchButton({ discard = null; proceed() }, Modifier.testTag("episodesDiscard")) {
                    Text(stringResource(Res.string.server_discard))
                }
            },
            dismissButton = { StitchTextButton({ discard = null }, Modifier.testTag("episodesKeep")) {
                Text(stringResource(Res.string.cancel_label))
            } },
        )
    }
}

@Composable
private fun EpisodeHeader(selection: EpisodeSelection, editable: Boolean, positionsOnly: Boolean) {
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
        if (review.identityConflicts.isNotEmpty()) {
            Text(stringResource(Res.string.episode_review_conflicts, review.identityConflicts.size),
                Modifier.testTag("episodesConflicts"), color = MaterialTheme.colorScheme.error)
        }
        if (positionsOnly) return@Column
        if (selection.selected.isNotEmpty() && selection.submitted == null && selection.existing.isNotEmpty()) {
            Text(stringResource(Res.string.episodes_pending), style = MaterialTheme.typography.bodySmall)
        }
        if (selection.submitted == null && selection.hasLinked) {
            WatchedControls(selection.expanded) {
                selection.expanded = !selection.expanded
            }
        }
        val count = selection.submitted
        if (count != null) {
            Text(stringResource(Res.string.episodes_added, count),
                Modifier.testTag("episodesResult").semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.primary)
        } else if (selection.missing.isNotEmpty()) {
            Text(stringResource(Res.string.episodes_hint))
            Text(stringResource(Res.string.episodes_history), style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                StitchOutlinedButton({ selection.selected = selection.selected + selection.regular },
                    Modifier.testTag("episodesSelect"), enabled = editable && !selection.selected.containsAll(selection.regular)) {
                    Text(stringResource(Res.string.episodes_select))
                }
                StitchTextButton({ selection.selected = emptySet() }, Modifier.testTag("episodesClear"),
                    enabled = editable && selection.selected.isNotEmpty()) { Text(stringResource(Res.string.episodes_clear)) }
            }
        }
    }
}

@Composable
private fun EpisodeRow(
    episode: RemoteEpisode,
    selection: EpisodeSelection,
    editable: Boolean,
    kind: ServerKind,
    onLink: () -> Unit,
    onChange: (EpisodeChange) -> Unit,
) {
    val identity = selection.review.identityFor(episode)
    val local = identity?.takeIf { it.sameNumber(episode) }?.local
    val selected = episode.id in selection.selected
    val heading = if (episode.season == 0) stringResource(Res.string.series_special_label, episode.number)
        else stringResource(Res.string.series_label, episode.season, episode.number)
    val remote = serverStatus(episode.played.takeUnless { local?.watched == true }, null, episode.positionTicks)
    val enabled = editable && local == null && episode in selection.missing
    Surface(Modifier.fillMaxWidth(), shape = PanelShape,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer) {
        Column {
            Row(Modifier.fillMaxWidth().testTag("episode-" + episode.id)
                .toggleable(selected, enabled = enabled, role = Role.Checkbox) { checked ->
                    selection.selected = if (checked) selection.selected + episode.id else selection.selected - episode.id
                }.padding(Gap), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Gap)) {
                StitchCheckbox(selected, onCheckedChange = null, enabled = enabled)
                Column(Modifier.weight(1f)) {
                    Text(heading, style = MaterialTheme.typography.labelLarge)
                    if (episode.title.isNotBlank()) Text(episode.title, style = MaterialTheme.typography.titleMedium)
                    if (remote.isNotBlank() || local?.watched != true) {
                        Text(stringResource(Res.string.server_remote, remote.ifBlank { stringResource(Res.string.sync_unknown) }))
                    }
                    if (local != null) {
                        val status = serverStatus(local.watched, null, local.progressMinutes.toLong() * 600_000_000L)
                        Text(stringResource(Res.string.episodes_existing, status), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (episode.id in selection.review.identityConflicts) {
                Text(stringResource(Res.string.episode_review_blocked), Modifier.padding(Gap).testTag("episodeConflict-" + episode.id),
                    color = MaterialTheme.colorScheme.error)
            }
            if (identity != null && selection.submitted == null) {
                EpisodeLinkRow(episode, identity, editable && selection.selected.isEmpty(), onLink)
            }
            if (identity?.matches(episode) == true && local != null && selection.submitted == null) {
                EpisodeActions(episode, local, kind, editable && selection.selected.isEmpty(),
                    selection.expanded, selection.review.embyPositionWrite, onChange)
            }
        }
    }
}

private const val EpisodeMinute = 600_000_000L

private fun RemoteEpisode.differsFrom(local: LocalEpisode): Boolean =
    positionTicks?.let { it / EpisodeMinute != local.progressMinutes.toLong() } == true

@Composable
private fun PositionReviewRow(
    episode: RemoteEpisode,
    local: LocalEpisode,
    kind: ServerKind,
    editable: Boolean,
    embyPositionWrite: Boolean,
    onSkip: () -> Unit,
    onChange: (EpisodeChange) -> Unit,
) {
    val heading = if (episode.season == 0) stringResource(Res.string.series_special_label, episode.number)
        else stringResource(Res.string.series_label, episode.season, episode.number)
    Surface(Modifier.fillMaxWidth(), shape = PanelShape, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(vertical = Gap), verticalArrangement = Arrangement.spacedBy(Gap)) {
            Column(Modifier.padding(horizontal = Gap)) {
                Text(listOf(heading, episode.title).filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.titleMedium)
                Text(stringResource(Res.string.sync_local, comparisonTime(local.progressMinutes * EpisodeMinute)))
                Text(stringResource(Res.string.server_remote, comparisonTime(requireNotNull(episode.positionTicks))))
            }
            EpisodeActions(episode, local, kind, editable, false, embyPositionWrite, onChange)
            StitchTextButton(onSkip, Modifier.padding(horizontal = Gap).testTag("episodeSkip-" + episode.id), enabled = editable) {
                Text(stringResource(Res.string.server_skip))
            }
        }
    }
}

private class EpisodeChange(
    val remote: RemoteEpisode,
    val local: LocalEpisode,
    val field: PlaybackField,
    val direction: SyncDirection,
    val label: StringResource,
)

@Composable
private fun EpisodeActions(
    episode: RemoteEpisode,
    local: LocalEpisode,
    kind: ServerKind,
    enabled: Boolean,
    manualWatched: Boolean,
    embyPositionWrite: Boolean,
    onChange: (EpisodeChange) -> Unit,
) {
    val canChangePosition = episode.differsFrom(local)
    val jellyfin = kind == ServerKind.JELLYFIN
    FlowRow(Modifier.padding(horizontal = Gap), horizontalArrangement = Arrangement.spacedBy(Gap)) {
        @Composable
        fun action(field: PlaybackField, direction: SyncDirection, label: StringResource) {
            StitchOutlinedButton({ onChange(EpisodeChange(episode, local, field, direction, label)) },
                Modifier.testTag("episode-${field.name}-${direction.name}-${episode.id}"), enabled = enabled) {
                Text(stringResource(label))
            }
        }
        if (manualWatched) {
            when (watchedDirection(local.watched, episode.played, episode.positionTicks)) {
                SyncDirection.PULL -> action(PlaybackField.PLAYED, SyncDirection.PULL, Res.string.sync_played_pull)
                SyncDirection.PUSH -> action(PlaybackField.PLAYED, SyncDirection.PUSH,
                    if (jellyfin) Res.string.sync_played_push else Res.string.comparison_emby_push)
                null -> if (episode.played == false && local.watched) {
                    Text(stringResource(Res.string.comparison_blocked), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (canChangePosition) {
            action(PlaybackField.POSITION, SyncDirection.PULL, Res.string.comparison_position_pull)
            if (jellyfin) action(PlaybackField.POSITION, SyncDirection.PUSH, Res.string.comparison_position_push)
            else if (embyPositionWrite && episode.played != null) {
                action(PlaybackField.POSITION, SyncDirection.PUSH, Res.string.emby_position_push)
            }
        }
    }
}

@Composable
private fun EpisodeConfirm(
    profile: ServerProfile,
    binding: ServerBinding,
    change: EpisodeChange,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    val row = change.remote
    val pull = change.direction == SyncDirection.PULL
    val experimental = !pull && profile.kind == ServerKind.EMBY
    var accepted by remember(change) { mutableStateOf(false) }
    StitchAlertDialog(
        scrollBody = false,
        onDismissRequest = onCancel,
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Gap)) {
                ProfileLabel(profile)
                Text(binding.title, style = MaterialTheme.typography.titleMedium)
                val number = if (row.season == 0) stringResource(Res.string.series_special_label, row.number)
                    else stringResource(Res.string.series_label, row.season, row.number)
                Text(listOf(number, row.title, row.id).filter { it.isNotBlank() }.joinToString(" · "))
                if (change.field == PlaybackField.POSITION) {
                    val server = requireNotNull(row.positionTicks)
                    val device = change.local.progressMinutes * EpisodeMinute
                    val previous = if (pull) device else server
                    val target = if (pull) server / EpisodeMinute * EpisodeMinute else device
                    Text(stringResource(Res.string.comparison_position), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(if (pull) Res.string.comparison_local else Res.string.comparison_remote,
                        comparisonTime(previous), comparisonTime(target)))
                    if (pull) Text(stringResource(Res.string.episodes_rounded, comparisonTime(server)))
                    if (experimental) Text(stringResource(Res.string.emby_position_warning),
                        color = MaterialTheme.colorScheme.error)
                    if (target < previous) {
                        Text(stringResource(if (target == 0L) Res.string.comparison_clear else Res.string.comparison_rewind),
                            Modifier.testTag("episodeWarning"), color = MaterialTheme.colorScheme.error)
                    }
                } else {
                    Text(stringResource(when {
                        pull -> Res.string.episodes_pull
                        experimental -> Res.string.episodes_experimental
                        else -> Res.string.episodes_push
                    }))
                }
                if (experimental) {
                    Row(Modifier.testTag("episodeEmbyConsent").heightIn(min = 48.dp).toggleable(accepted, role = Role.Checkbox) { accepted = it },
                        verticalAlignment = Alignment.CenterVertically) {
                        StitchCheckbox(accepted, onCheckedChange = null)
                        Text(stringResource(Res.string.comparison_emby_consent))
                    }
                }
            }
        },
        confirmButton = {
            StitchButton(onConfirm, Modifier.testTag("episodeConfirm"), enabled = !experimental || accepted) {
                Text(stringResource(change.label))
            }
        },
        dismissButton = {
            StitchTextButton(onCancel, Modifier.testTag("episodeCancel")) { Text(stringResource(Res.string.cancel_label)) }
        },
    )
}
