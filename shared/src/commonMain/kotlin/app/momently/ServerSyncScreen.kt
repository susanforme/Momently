package app.momently

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private object SyncPage : NavigationEventInfo()

private sealed class Change(val binding: ServerBinding, val label: StringResource) {
    class Unlink(binding: ServerBinding) : Change(binding, Res.string.sync_unlink)
    class Played(val review: FavoriteReview, val direction: SyncDirection, val experimental: Boolean) : Change(
        review.binding, when {
            direction == SyncDirection.PULL -> Res.string.sync_played_pull
            experimental -> Res.string.comparison_emby_push
            else -> Res.string.sync_played_push
        },
    )
    class Field(val review: FavoriteReview, val field: PlaybackField, val direction: SyncDirection) : Change(
        review.binding, when (field) {
            PlaybackField.RATING -> if (direction == SyncDirection.PULL) Res.string.comparison_rating_pull else Res.string.comparison_rating_push
            PlaybackField.POSITION -> when {
                direction == SyncDirection.PULL -> Res.string.comparison_position_pull
                review.embyPositionWrite -> Res.string.emby_position_push
                else -> Res.string.comparison_position_push
            }
            PlaybackField.PLAYED -> error("Use the watched status review")
        },
    )
    class Favorite(val review: FavoriteReview, val direction: SyncDirection) : Change(
        review.binding, when {
            review.remoteFavorite == review.binding.localFavorite -> Res.string.sync_confirm_match
            direction == SyncDirection.PULL -> Res.string.sync_pull
            else -> Res.string.sync_push
        },
    )
}

private class PosterPreview(val binding: ServerBinding, val artwork: Artwork, val image: ImageBitmap)

private class SyncFlow(
    private val manager: ServerManager,
    private val profile: ServerProfile,
    private val scope: CoroutineScope,
) {
    var rows by mutableStateOf<List<ServerBinding>?>(null)
    var review by mutableStateOf<FavoriteReview?>(null)
    var unavailable by mutableStateOf<UnavailableLink?>(null)
        private set
    var pending by mutableStateOf<Change?>(null)
    var poster by mutableStateOf<PosterPreview?>(null)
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
                    failure is ServerFailure && failure.reason == ServerError.BUSY -> Res.string.settings_busy
                    failure is ServerFailure && failure.reason == ServerError.VAULT -> Res.string.settings_vault
                    label == Res.string.server_poster_loading && failure is ServerFailure &&
                        failure.reason == ServerError.UNSUPPORTED -> Res.string.server_poster_unavailable
                    failure is ServerFailure && failure.reason == ServerError.UNSUPPORTED -> Res.string.server_unsupported
                    label == Res.string.sync_pushing -> Res.string.sync_uncertain
                    else -> when ((failure as? ServerFailure)?.reason) {
                        ServerError.AUTH -> Res.string.server_expired
                        ServerError.OFFLINE -> Res.string.server_network_error
                        ServerError.FORBIDDEN -> Res.string.server_denied
                        ServerError.ACCOUNT -> Res.string.server_mismatch
                        ServerError.ITEM_UNAVAILABLE -> Res.string.link_unavailable_batch
                        ServerError.STALE -> if (label == Res.string.link_unavailable_checking) {
                            Res.string.link_unavailable_changed
                        } else Res.string.sync_stale
                        ServerError.UNSUPPORTED -> Res.string.server_unsupported
                        else -> when (label) {
                            Res.string.sync_comparing -> Res.string.sync_compare_failed
                            Res.string.server_poster_loading -> Res.string.server_poster_invalid
                            else -> Res.string.server_storage_error
                        }
                    }
                }
            } finally {
                progress = null
            }
        }
    }

    fun refresh() = run(Res.string.server_loading) { load() }

    fun compare(row: ServerBinding) = run(Res.string.sync_comparing) {
        discardUnavailable()
        val fresh = try {
            manager.compare(profile, row)
        } catch (failure: ServerFailure) {
            val preview = failure.unavailable
            if (failure.reason != ServerError.ITEM_UNAVAILABLE || preview == null ||
                preview.binding != row || row.profileId != profile.id) throw failure
            unavailable = preview
            return@run
        }
        if (fresh.binding != row) throw ServerFailure(ServerError.STALE)
        review = fresh
    }

    fun discardUnavailable() {
        val previous = unavailable ?: return
        unavailable = null
        manager.discardUnavailable(profile, previous)
    }

    fun unlinkUnavailable(preview: UnavailableLink) {
        if (!idle || unavailable !== preview) return
        unavailable = null
        run(Res.string.link_unavailable_checking) {
            try {
                manager.unlinkUnavailable(profile, preview)
                notice = Res.string.sync_unlinked
                load()
            } finally {
                manager.discardUnavailable(profile, preview)
            }
        }
    }

    fun previewPoster(row: ServerBinding) = run(Res.string.server_poster_loading) {
        val cover = manager.previewPoster(profile, row)
        try {
            val bitmap = CoverDecoder().decode(cover)
            if (!manager.posterActive(profile, cover).first()) throw ServerFailure(ServerError.STALE)
            poster = PosterPreview(row, cover, bitmap)
        } finally {
            if (poster?.artwork !== cover) manager.discardPoster(profile, cover)
        }
    }

    fun discardPoster() {
        val previous = poster ?: return
        poster = null
        manager.discardPoster(profile, previous.artwork)
    }

    suspend fun watchPoster(preview: PosterPreview) {
        manager.posterActive(profile, preview.artwork).first { !it }
        if (poster === preview) discardPoster()
    }

    fun applyPoster(preview: PosterPreview, store: EnrichmentStore) {
        if (!idle || poster !== preview) return
        poster = null
        run(Res.string.server_saving) {
            try {
                manager.confirmPoster(profile, preview.binding, preview.artwork, store)
                notice = Res.string.server_poster_applied
            } finally {
                manager.discardPoster(profile, preview.artwork)
            }
        }
    }

    fun confirm(change: Change) {
        if (pending !== change || !idle) return
        pending = null
        // Consume the review before dispatch. Even an uncertain write requires a new online check.
        review = null
        val push = when (change) {
            is Change.Favorite -> change.direction == SyncDirection.PUSH
            is Change.Played -> change.direction == SyncDirection.PUSH
            is Change.Field -> change.direction == SyncDirection.PUSH
            is Change.Unlink -> false
        }
        run(if (push) Res.string.sync_pushing else Res.string.server_saving) {
            when (change) {
                is Change.Unlink -> {
                    manager.unlink(profile, change.binding)
                    notice = Res.string.sync_unlinked
                }
                is Change.Played -> {
                    if (change.review.playedDirection(profile.kind) != change.direction) throw ServerFailure(ServerError.STALE)
                    manager.syncPlayed(profile, change.review, change.direction)
                    notice = when {
                        !push -> Res.string.sync_played_pull_ok
                        profile.kind == ServerKind.EMBY -> Res.string.comparison_emby_ok
                        else -> Res.string.sync_played_push_ok
                    }
                }
                is Change.Field -> {
                    if (!change.allowed(profile.kind)) throw ServerFailure(ServerError.STALE)
                    manager.syncField(profile, change.review, change.field, change.direction)
                    notice = if (push) Res.string.comparison_verified else Res.string.comparison_updated
                }
                is Change.Favorite -> {
                    manager.syncFavorite(profile, change.review, change.direction)
                    notice = when {
                        change.review.remoteFavorite == change.binding.localFavorite -> Res.string.sync_match_ok
                        push -> Res.string.sync_push_ok
                        else -> Res.string.sync_pull_ok
                    }
                }
            }
            load()
        }
    }
}

@Composable
internal fun ServerSyncScreen(
    manager: ServerManager,
    profile: ServerProfile,
    conflictsInitially: Boolean = false,
    target: ServerBinding? = null,
    logsInitially: Boolean = false,
    openSettings: (() -> Unit)? = null,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val flow = remember(manager, profile) { SyncFlow(manager, profile, scope) }
    DisposableEffect(flow) {
        onDispose {
            flow.discardPoster()
            flow.discardUnavailable()
        }
    }
    val connected by manager.connected.collectAsState(emptySet())
    val online = profile.id in connected
    var tab by remember(flow) { mutableStateOf(if (logsInitially) ReviewTab.Logs else ReviewTab.Changes) }
    val backFocus = remember { FocusRequester() }
    val queryState = remember(flow) { TextFieldState() }
    val query = queryState.text.toString()
    var conflictsOnly by remember(flow, conflictsInitially) { mutableStateOf(conflictsInitially) }
    var savedLinks by remember(flow) { mutableStateOf<ServerBinding?>(null) }
    var episodes by remember(flow) { mutableStateOf<ServerBinding?>(null) }
    var favorites by remember(flow) { mutableStateOf<FavoriteBatch?>(null) }
    val activeFavorites = favorites
    if (activeFavorites != null) {
        FavoriteBatchScreen(activeFavorites, online) {
            favorites = null
            // Returning reinstates the initial local load. Do not expose stale rows in between.
            flow.rows = null
        }
        return
    }
    val localSeries = savedLinks
    if (localSeries != null) {
        SavedEpisodeLinksScreen(manager, profile, localSeries) {
            savedLinks = null
            flow.rows = null
        }
        return
    }
    val activeSeries = episodes
    if (activeSeries != null) {
        EpisodeImportScreen(manager, profile, activeSeries) { episodes = null }
        return
    }
    val review = flow.review
    fun back() {
        when {
            !flow.idle -> return
            flow.poster != null -> flow.discardPoster()
            flow.unavailable != null -> flow.discardUnavailable()
            flow.pending != null -> flow.pending = null
            review != null -> flow.review = null
            else -> onBack()
        }
    }
    if (LocalNavigationEventDispatcherOwner.current != null) {
        NavigationBackHandler(state = rememberNavigationEventState(SyncPage), onBackCompleted = ::back)
    }
    LaunchedEffect(flow) { flow.refresh() }
    LaunchedEffect(review, flow.idle) { if (flow.idle) backFocus.focusAfterLayout() }
    SyncReviewFrame(Modifier.fillMaxSize().imePadding().onPreviewKeyEvent {
        if (it.type == KeyEventType.KeyDown && it.key == Key.Escape) {
            back()
            true
        } else false
    }) {
        Column(Modifier.fillMaxSize()) {
            val inlineAccount = !LocalShellCompact.current && review == null && layoutFontScale <= 1.25f
            SettingsDetailHeader(
                stringResource(if (review == null) Res.string.source_review_title else Res.string.sync_review),
                stringResource(Res.string.server_up), ::back,
                Modifier.focusRequester(backFocus).testTag("syncBack"), enabled = flow.idle,
                action = if (review != null) null else ({
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (inlineAccount) Text(
                            profile.kind.label + " · " + profile.username + " · " + profile.baseUrl.substringAfter("://"),
                            Modifier.widthIn(max = 228.dp), maxLines = 2,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        SettingsAction(stringResource(Res.string.server_refresh), "syncRefresh", Glyph.Refresh,
                            enabled = flow.idle, click = flow::refresh)
                    }
                }),
            )
            val inset = if (LocalShellCompact.current) 16.dp else 24.dp
            Column(Modifier.widthIn(max = 672.dp).fillMaxSize().padding(horizontal = inset),
                verticalArrangement = Arrangement.spacedBy(Gap)) {
                if (!inlineAccount) Spacer(Modifier.height(inset - Gap))
                (flow.progress ?: flow.error ?: flow.notice)?.let { message ->
                    val tone = when {
                        flow.error != null -> FeedbackTone.Error
                        flow.progress != null -> FeedbackTone.Info
                        else -> FeedbackTone.Success
                    }
                    StitchAlert(stringResource(message), tone, Modifier.testTag("syncNotice"),
                        dismiss = if (flow.idle) ({ flow.error = null; flow.notice = null }) else null,
                        closeTag = "syncNoticeClose")
                }
                if (!flow.idle) BusyBar(Modifier.fillMaxWidth())
                if (review == null) {
                    // A deep link may outlive an unlink, reimport or local edit. Only use today's binding.
                    val rows = remember(flow.rows, target) {
                        if (target == null) flow.rows else flow.rows?.filter {
                            it.profileId == target.profileId && it.viewId == target.viewId &&
                                it.remoteId == target.remoteId && it.ref == target.ref
                        }
                    }
                    val count = remember(rows) { rows.orEmpty().count { it.conflict } }
                    if (target == null) ReviewTabs(tab, count, flow.idle) { tab = it }
                    val filtered = remember(rows, query, conflictsOnly) {
                        val term = query.trim()
                        rows.orEmpty().filter { row ->
                            (!conflictsOnly || row.conflict) && (row.title.contains(term, true) || row.remoteTitle.contains(term, true))
                        }
                    }
                    if (tab != ReviewTab.Changes) {
                        ReviewSupplement(tab, manager, profile, rows, openSettings)
                    } else LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("syncBindings"), contentPadding = PaddingValues(bottom = Gutter),
                        verticalArrangement = Arrangement.spacedBy(Gap)) {
                        if (!inlineAccount) item { ProfileLabel(profile) }
                        if (!online) item {
                            Text(stringResource(Res.string.sync_offline), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (rows != null && (count > 0 || conflictsOnly)) item {
                            StitchChoice(
                                selected = conflictsOnly,
                                onClick = { conflictsOnly = !conflictsOnly },
                                label = { Text(stringResource(Res.string.sync_conflicts_filter, count)) },
                                modifier = Modifier.testTag("syncConflictsOnly"), removable = true,
                            )
                        }
                        if (rows != null && conflictsOnly && count == 0) item {
                            Text(stringResource(Res.string.sync_conflicts_empty), Modifier.testTag("syncNoConflicts"))
                        } else if (rows != null && rows.isEmpty()) item {
                            Text(stringResource(if (target == null) Res.string.sync_empty else Res.string.stitch_settings_source_link_gone), Modifier.testTag("syncEmpty"))
                        }
                        if (!rows.isNullOrEmpty() && (!conflictsOnly || count > 0)) {
                            item {
                                StitchSearch(queryState, stringResource(Res.string.sync_query),
                                    Modifier.fillMaxWidth().testTag("syncQuery"))
                            }
                            if (online && filtered.isNotEmpty()) item {
                                BatchActions(profile, filtered, online && flow.idle) { field ->
                                    if (online && flow.idle && favorites == null) {
                                        favorites = manager.reviewBatch(profile, filtered, field)
                                    }
                                }
                            }
                            if (filtered.isEmpty()) item { Text(stringResource(Res.string.sync_no_matches)) }
                            items(filtered) { row ->
                                SettingsPanel(Modifier.fillMaxWidth(), attention = row.conflict) {
                                    Column(Modifier.padding(Gutter), verticalArrangement = Arrangement.spacedBy(Gap)) {
                                        if (row.conflict) {
                                            Text(stringResource(Res.string.sync_conflict), Modifier.testTag("syncConflict-" + row.remoteId),
                                                style = MaterialTheme.typography.labelLarge)
                                        }
                                        BindingTitle(row)
                                        val saved = serverStatus(row.played.takeUnless { row.localPlayed == true },
                                            row.remoteFavorite, row.positionTicks)
                                        val remote = if (saved.isNotBlank() || row.localPlayed != true) {
                                            saved.ifBlank { stringResource(Res.string.sync_unknown) }
                                        } else null
                                        ReviewComparison(
                                            serverStatus(row.localPlayed, row.localFavorite, row.localPositionTicks),
                                            remote, snapshot = true,
                                        )
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                                            StitchOutlinedButton({ flow.compare(row) }, Modifier.testTag("syncCompare-" + row.remoteId),
                                                enabled = online && flow.idle) { Text(stringResource(Res.string.sync_compare)) }
                                            if (row.ref.kind == MediaKind.SERIES) {
                                                StitchOutlinedButton({ episodes = row }, Modifier.testTag("syncEpisodes-" + row.remoteId),
                                                    enabled = online && flow.idle) { Text(stringResource(Res.string.episodes_open)) }
                                                StitchTextButton({ savedLinks = row }, Modifier.testTag("syncSavedEpisodes-" + row.remoteId),
                                                    enabled = flow.idle) { Text(stringResource(Res.string.saved_episodes_open)) }
                                            }
                                            StitchOutlinedButton({ flow.previewPoster(row) }, Modifier.testTag("syncPoster-" + row.remoteId),
                                                enabled = online && flow.idle) { Text(stringResource(Res.string.server_poster_preview)) }
                                            StitchTextButton({ flow.pending = Change.Unlink(row) }, Modifier.testTag("syncUnlink-" + row.remoteId),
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
                        ProfileLabel(profile)
                        BindingTitle(review.binding)
                        val remotePlayed = review.played.takeUnless { review.binding.localPlayed == true }
                        ReviewComparison(
                            serverStatus(review.binding.localPlayed, review.binding.localFavorite, review.binding.localPositionTicks),
                            serverStatus(remotePlayed, review.remoteFavorite, review.positionTicks),
                            snapshot = false,
                        )
                        if (review.remoteFavorite == review.binding.localFavorite) {
                            Text(stringResource(Res.string.sync_equal))
                            if (review.binding.conflict) {
                                StitchOutlinedButton({ flow.pending = Change.Favorite(review, SyncDirection.PULL) },
                                    Modifier.testTag("syncConfirmMatch"), enabled = online && flow.idle) {
                                    Text(stringResource(Res.string.sync_confirm_match))
                                }
                            }
                        } else {
                            Text(stringResource(Res.string.sync_scope))
                            StitchButton({ flow.pending = Change.Favorite(review, SyncDirection.PULL) },
                                Modifier.testTag("syncPull"), enabled = online && flow.idle) { Text(stringResource(Res.string.sync_pull)) }
                            StitchOutlinedButton({ flow.pending = Change.Favorite(review, SyncDirection.PUSH) },
                                Modifier.testTag("syncPush"), enabled = online && flow.idle) { Text(stringResource(Res.string.sync_push)) }
                        }
                        if (review.binding.ref.kind == MediaKind.MOVIE) {
                            PlayedActions(profile, review, flow, online)
                            FieldActions(profile, review, PlaybackField.POSITION, flow, online)
                        }
                        if (profile.kind == ServerKind.JELLYFIN) FieldActions(profile, review, PlaybackField.RATING, flow, online)
                        if (!online) Text(stringResource(Res.string.sync_offline))
                    }
                }
            }
        }
    }
    flow.unavailable?.let { preview ->
        if (!online) {
            LaunchedEffect(preview) { flow.discardUnavailable() }
        } else {
            UnavailableLinkDialog(
                profile, preview, flow::discardUnavailable,
                retry = { if (flow.unavailable === preview) flow.compare(preview.binding) },
                unlink = { flow.unlinkUnavailable(preview) },
            )
        }
    }
    flow.poster?.let { preview ->
        if (!online) {
            LaunchedEffect(preview) { flow.discardPoster() }
        } else {
            val store = LocalSources.current.store
            var accepted by remember(preview) { mutableStateOf(false) }
            LaunchedEffect(preview) { flow.watchPoster(preview) }
            fun cancel() { flow.discardPoster() }
            StitchAlertDialog(
                scrollBody = false,
                onDismissRequest = ::cancel,
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Gap)) {
                        ProfileLabel(profile)
                        BindingTitle(preview.binding)
                        Image(preview.image, preview.binding.title,
                            Modifier.fillMaxWidth().height(180.dp).testTag("syncPosterPreview"))
                        Text(stringResource(Res.string.server_poster_warning))
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("syncPosterConsent")
                                .toggleable(accepted, role = Role.Checkbox) { accepted = it },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            StitchCheckbox(accepted, null)
                            Text(stringResource(Res.string.metadata_rights), Modifier.padding(start = 8.dp))
                        }
                    }
                },
                confirmButton = {
                    StitchButton({ flow.applyPoster(preview, store) }, Modifier.testTag("syncPosterApply"),
                        enabled = accepted && flow.idle) { Text(stringResource(Res.string.server_poster_apply)) }
                },
                dismissButton = {
                    StitchTextButton(::cancel, Modifier.testTag("syncPosterCancel")) { Text(stringResource(Res.string.cancel_label)) }
                },
            )
        }
    }
    flow.pending?.let { change ->
        fun cancel() { flow.pending = null }
        val embyPosition = change is Change.Field && change.field == PlaybackField.POSITION &&
            change.direction == SyncDirection.PUSH && profile.kind == ServerKind.EMBY
        val experimental = change is Change.Played && change.experimental || embyPosition
        var accepted by remember(change) { mutableStateOf(false) }
        StitchConfirmation(
            FeedbackAction(stringResource(change.label), "syncConfirm") { flow.confirm(change) },
            ::cancel, enabled = (online || change is Change.Unlink) && (!experimental || accepted),
        ) {
            ProfileLabel(profile)
            BindingTitle(change.binding)
            val message = when (change) {
                is Change.Unlink -> stringResource(Res.string.sync_unlink_prompt)
                is Change.Played -> stringResource(change.prompt())
                is Change.Field -> {
                    Text(stringResource(change.heading()), style = MaterialTheme.typography.titleMedium)
                    val action = if (change.direction == SyncDirection.PULL) Res.string.comparison_local else Res.string.comparison_remote
                    stringResource(action, change.display(change.previous), change.display(change.value))
                }
                is Change.Favorite -> {
                    val local = favorite(change.binding.localFavorite)
                    val remote = favorite(change.review.remoteFavorite)
                    when {
                        change.review.remoteFavorite == change.binding.localFavorite -> stringResource(Res.string.sync_match_prompt, local)
                        change.direction == SyncDirection.PULL -> stringResource(Res.string.sync_pull_prompt, local, remote)
                        else -> stringResource(Res.string.sync_push_prompt, remote, local)
                    }
                }
            }
            Text(message)
            if (change is Change.Field) FieldWarning(change)
            if (embyPosition) StitchAlert(stringResource(Res.string.emby_position_warning), FeedbackTone.Warning)
            if (experimental) {
                Row(Modifier.testTag("syncEmbyConsent").heightIn(min = 48.dp).toggleable(accepted, role = Role.Checkbox) { accepted = it },
                    verticalAlignment = Alignment.CenterVertically) {
                    StitchCheckbox(accepted, onCheckedChange = null)
                    Text(stringResource(Res.string.comparison_emby_consent))
                }
            }
            if (change is Change.Favorite && change.direction == SyncDirection.PUSH && profile.kind == ServerKind.EMBY) {
                StitchAlert(stringResource(Res.string.sync_emby_warning), FeedbackTone.Warning)
            }
        }
    }
}

@Composable
internal fun BindingTitle(row: ServerBinding) {
    val kind = stringResource(if (row.ref.kind == MediaKind.MOVIE) Res.string.server_movie else Res.string.server_series)
    Text(kind + " · " + row.title, style = MaterialTheme.typography.titleMedium)
    Text(stringResource(Res.string.sync_title, row.remoteTitle) + " · " + row.remoteId,
        style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun favorite(value: Boolean) = stringResource(
    if (value) Res.string.server_status_favorite else Res.string.server_status_not_favorite,
)

// Marking watched is one-way per change. Never offer a reset or discard a resume point.
internal fun FavoriteReview.playedDirection(kind: ServerKind): SyncDirection? {
    if (binding.ref.kind != MediaKind.MOVIE) return null
    return when (kind) {
        ServerKind.EMBY, ServerKind.JELLYFIN -> watchedDirection(binding.localPlayed, played, positionTicks)
    }
}

@Composable
internal fun WatchedControls(expanded: Boolean, onToggle: () -> Unit) {
    StitchTextButton(onToggle, Modifier.testTag("syncPlayedAdvanced")) {
        Text(stringResource(if (expanded) Res.string.settings_watched_hide else Res.string.settings_watched_manual))
    }
}

@Composable
private fun PlayedActions(profile: ServerProfile, review: FavoriteReview, flow: SyncFlow, online: Boolean) {
    var expanded by remember(review) { mutableStateOf(false) }
    HorizontalDivider()
    WatchedControls(expanded) { expanded = !expanded }
    if (!expanded) return
    Text(stringResource(Res.string.sync_played), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
    val direction = review.playedDirection(profile.kind)
    if (direction == null) {
        val message = when {
            review.binding.localPlayed == null || review.played == null -> Res.string.sync_played_unknown
            review.binding.localPlayed == review.played -> Res.string.sync_played_equal
            else -> Res.string.comparison_blocked
        }
        Text(stringResource(message), Modifier.testTag("syncPlayedReadOnly"))
    } else {
        val pull = direction == SyncDirection.PULL
        val change = Change.Played(review, direction, !pull && profile.kind == ServerKind.EMBY)
        Text(stringResource(change.prompt()))
        StitchOutlinedButton(
            { flow.pending = change },
            Modifier.testTag(if (pull) "syncPlayedPull" else "syncPlayedPush"),
            enabled = online && flow.idle,
        ) { Text(stringResource(change.label)) }
    }
}

private fun Change.Played.prompt() = when {
    direction == SyncDirection.PULL -> Res.string.sync_played_pull_prompt
    experimental -> Res.string.comparison_emby_prompt
    else -> Res.string.sync_played_push_prompt
}

private val Change.Field.local: Long?
    get() = if (field == PlaybackField.RATING) binding.localRating?.toLong() else binding.localPositionTicks
private val Change.Field.remote: Long?
    get() = if (field == PlaybackField.RATING) review.remoteRating?.toLong() else review.positionTicks
private val Change.Field.value get() = if (direction == SyncDirection.PULL) remote else local
private val Change.Field.previous get() = if (direction == SyncDirection.PULL) local else remote

private fun Change.Field.allowed(kind: ServerKind): Boolean {
    val target = value ?: return false
    if (target == previous) return false
    return when (field) {
        PlaybackField.POSITION -> binding.ref.kind == MediaKind.MOVIE && previous != null && target >= 0 &&
            (direction == SyncDirection.PULL || kind == ServerKind.JELLYFIN ||
                review.embyPositionWrite && review.played != null && !binding.conflict)
        PlaybackField.RATING -> kind == ServerKind.JELLYFIN && !review.ratingUnsupported && target in 0L..20L &&
            binding.ref.kind in listOf(MediaKind.MOVIE, MediaKind.SERIES)
        PlaybackField.PLAYED -> false
    }
}

private fun Change.Field.heading() =
    if (field == PlaybackField.RATING) Res.string.comparison_rating else Res.string.comparison_position

@Composable
private fun Change.Field.display(value: Long?): String {
    if (value == null) return stringResource(Res.string.sync_unknown)
    if (field == PlaybackField.RATING) return ratingText(value.toInt()) + " / 10"
    return comparisonTime(value)
}

@Composable
private fun FieldActions(
    profile: ServerProfile,
    review: FavoriteReview,
    field: PlaybackField,
    flow: SyncFlow,
    online: Boolean,
) {
    val pull = Change.Field(review, field, SyncDirection.PULL)
    val push = Change.Field(review, field, SyncDirection.PUSH)
    val tag = if (field == PlaybackField.RATING) "syncRating" else "syncPosition"
    HorizontalDivider()
    Text(stringResource(pull.heading()), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
    Text(stringResource(Res.string.sync_local, pull.display(pull.local)), Modifier.testTag(tag + "Local"))
    Text(stringResource(Res.string.server_remote, pull.display(pull.remote)), Modifier.testTag(tag + "Remote"))
    if (field == PlaybackField.RATING && review.ratingUnsupported) {
        Text(stringResource(Res.string.batch_rating_unsupported), Modifier.testTag("syncRatingUnsupported"))
    } else if (pull.remote == null) Text(stringResource(Res.string.comparison_missing))
    else if (pull.remote == pull.local) Text(stringResource(Res.string.comparison_same))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
        if (pull.allowed(profile.kind)) {
            StitchOutlinedButton({ flow.pending = pull }, Modifier.testTag(tag + "Pull"), enabled = online && flow.idle) {
                Text(stringResource(pull.label))
            }
        }
        if (push.allowed(profile.kind)) {
            StitchOutlinedButton({ flow.pending = push }, Modifier.testTag(tag + "Push"), enabled = online && flow.idle) {
                Text(stringResource(push.label))
            }
        }
    }
}

@Composable
private fun FieldWarning(change: Change.Field) {
    val next = change.value ?: return
    val warning = when {
        change.field == PlaybackField.RATING && change.direction == SyncDirection.PUSH -> Res.string.comparison_rating_warning
        change.field != PlaybackField.POSITION -> return
        next == 0L -> Res.string.comparison_clear
        next < (change.previous ?: 0L) -> Res.string.comparison_rewind
        else -> return
    }
    StitchAlert(stringResource(warning), FeedbackTone.Warning, Modifier.testTag("syncFieldWarning"))
}
