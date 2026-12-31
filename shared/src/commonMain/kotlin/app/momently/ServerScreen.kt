package app.momently

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private object ServersPage : NavigationEventInfo()
private data class Accounts(val profiles: List<ServerProfile>, val connected: Set<String>, val failed: Boolean = false)
private class ConfirmationRequest(val message: String, val action: StringResource, val confirm: () -> Unit)

private sealed class Step(val title: StringResource) {
    object Index : Step(Res.string.appearance_sync)
    object Providers : Step(Res.string.stitch_settings_sources)
    class Sync(val profile: ServerProfile, val origin: Step = Index, val binding: ServerBinding? = null, val logs: Boolean = false) : Step(Res.string.server_sync)
    class Settings(val profile: ServerProfile) : Step(Res.string.settings_action)
    class Login(val profile: ServerProfile?) : Step(if (profile == null) Res.string.server_add else Res.string.server_signin)
    class Browse(val profile: ServerProfile, val views: List<ServerView>) : Step(Res.string.server_libraries)
    class Events(val source: Browse, val review: HistoryPreview) : Step(Res.string.server_history) {
        val selected = mutableStateMapOf<String, Boolean>().apply {
            review.events.forEach { put(it.id, true) }
        }
        var expired by mutableStateOf(false)
    }
    class Review(
        val source: Browse, val view: ServerView, val offset: Int, val page: ImportPage, val discovery: Boolean,
    ) : Step(Res.string.server_preview) {
        val visible = if (discovery) page.rows.filter { it.match != MatchKind.LINKED } else page.rows
        val defaults: Map<RemoteItem, ImportChoice> = if (discovery) emptyMap() else page.rows.mapNotNull { row ->
            val target = when (row.match) {
                MatchKind.LINKED, MatchKind.EXTERNAL -> row.candidates.firstOrNull()?.id ?: return@mapNotNull null
                MatchKind.NEW -> null
                MatchKind.SUGGESTED, MatchKind.AMBIGUOUS, MatchKind.CONFLICT -> return@mapNotNull null
            }
            row.item to ImportChoice(row.item, target, row)
        }.toMap()
        val choices = mutableStateMapOf<RemoteItem, ImportChoice>().apply { putAll(defaults) }
        var needsRefresh by mutableStateOf(false)
        val canFinish get() = !discovery && choices.isEmpty() && page.nextOffset == null && view.resumeOffset != null
    }
    class Receipt(val review: Review, val result: ImportResult) : Step(
        if (review.canFinish) Res.string.server_position_cleared else Res.string.server_results,
    ) {
        // Only an applied page advances the saved position. A preview or skip leaves it intact.
        val view = if (review.discovery) review.view else review.view.copy(resumeOffset = review.page.nextOffset)
        val source = Browse(review.source.profile, review.source.views.map { if (it.id == view.id) view else it })
    }
}

private class ServerFlow(
    val manager: ServerManager,
    private val scope: CoroutineScope,
    private val exit: () -> Unit,
) {
    var step by mutableStateOf<Step>(Step.Index)
    private var providerOrigin: Step? = null

    fun providers(origin: Step?) {
        providerOrigin = origin
        navigate(Step.Providers)
    }

    var busy by mutableStateOf<StringResource?>(null)
    var error by mutableStateOf<StringResource?>(null)
    var notice by mutableStateOf<StringResource?>(null)
    var confirmation by mutableStateOf<ConfirmationRequest?>(null)
    val idle get() = busy == null

    fun navigate(destination: Step) {
        error = null
        notice = null
        step = destination
    }

    fun back(discard: String) {
        if (!idle) return
        when (val current = step) {
            is Step.Index -> exit()
            Step.Providers -> providerOrigin?.let(::navigate) ?: exit()
            is Step.Login, is Step.Browse, is Step.Sync, is Step.Settings -> navigate(Step.Index)
            is Step.Receipt -> navigate(current.source)
            is Step.Events -> navigate(current.source)
            is Step.Review -> leaveReview(current, discard) { navigate(current.source) }
        }
    }

    fun leaveReview(review: Step.Review, message: String, proceed: () -> Unit) {
        if (review.choices.toMap() == review.defaults) proceed()
        else confirmation = ConfirmationRequest(message, Res.string.server_discard, proceed)
    }

    fun start(
        label: StringResource,
        stale: StringResource = Res.string.server_stale,
        vaultError: StringResource = Res.string.settings_vault,
        responseError: StringResource = Res.string.server_response,
        task: suspend () -> Unit,
    ) {
        if (!idle) return
        busy = label
        error = null
        notice = null
        scope.launch {
            try {
                task()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: ServerFailure) {
                error = when (failure.reason) {
                    ServerError.BUSY -> Res.string.settings_busy
                    ServerError.VAULT -> vaultError
                    ServerError.ADDRESS -> Res.string.server_invalid_address
                    ServerError.AUTH -> if (step is Step.Login) Res.string.server_auth_error else {
                        navigate(Step.Index)
                        Res.string.server_expired
                    }
                    ServerError.FORBIDDEN -> Res.string.server_denied
                    ServerError.OFFLINE -> Res.string.server_network_error
                    ServerError.RESPONSE -> responseError
                    ServerError.ACCOUNT -> Res.string.server_mismatch
                    ServerError.STALE, ServerError.ITEM_UNAVAILABLE -> stale
                    ServerError.DUPLICATE -> Res.string.server_duplicate
                    ServerError.UNSUPPORTED -> Res.string.server_unsupported
                }
            } catch (_: Exception) {
                error = Res.string.server_storage_error
            } finally {
                busy = null
            }
        }
    }

    suspend fun browse(profile: ServerProfile) {
        busy = Res.string.server_loading
        navigate(Step.Browse(profile, manager.views(profile)))
    }

    fun preview(source: Step.Browse, view: ServerView, offset: Int, discovery: Boolean = false) = start(
        Res.string.server_loading,
        stale = if (offset > 0 && !discovery) Res.string.server_resume_stale else Res.string.server_stale,
    ) {
        // Starting another preview consumes the old one, even when loading the next page fails.
        (step as? Step.Review)?.needsRefresh = true
        val page = if (discovery) manager.previewDiscovery(source.profile, view, offset)
            else manager.preview(source.profile, view, offset)
        navigate(Step.Review(source, view, offset, page, discovery))
    }

    fun applyPage(review: Step.Review, finishOnly: Boolean = false) {
        if (step !== review || review.needsRefresh) return
        val approved = review.page.rows.mapNotNull { review.choices[it.item] }
        if (finishOnly && !review.canFinish || !finishOnly && approved.isEmpty()) return
        start(Res.string.server_saving) {
            review.needsRefresh = true
            val result = manager.importItems(review.source.profile, review.view, approved)
            navigate(Step.Receipt(review, result))
        }
    }
}

@Composable
internal fun ServerScreen(
    manager: ServerManager,
    serverPermissions: @Composable () -> Unit = {},
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val exit by rememberUpdatedState(onBack)
    val flow = remember(manager) { ServerFlow(manager, scope) { exit() } }
    val home = LocalSettingsHome.current
    LaunchedEffect(manager, home) {
        if (home == null || home.servers !== manager) return@LaunchedEffect
        val shortcut = home.sourceShortcut
        home.sourceShortcut = null
        when (shortcut) {
            SourceShortcut.Add -> flow.navigate(Step.Login(null))
            SourceShortcut.Providers -> flow.providers(null)
            is SourceShortcut.Settings -> flow.navigate(Step.Settings(shortcut.profile))
            is SourceShortcut.Review -> flow.navigate(Step.Sync(shortcut.profile, binding = shortcut.binding))
            null -> Unit
        }
    }
    val discard = stringResource(Res.string.server_discard_prompt)
    val backFocus = remember { FocusRequester() }
    val step = flow.step
    var sources by remember(manager, LocalShellCompact.current) { mutableStateOf(false) }
    SettingsNavigationGuard(sources || step != Step.Index || !flow.idle || flow.confirmation != null)
    if (step is Step.Sync) {
        ServerSyncScreen(manager, step.profile, conflictsInitially = step.origin is Step.Settings,
            target = step.binding, logsInitially = step.logs, openSettings = { flow.navigate(Step.Settings(step.profile)) }) {
            flow.navigate(step.origin)
        }
        return
    }
    if (step is Step.Settings) {
        key(step.profile) {
            SyncSettingsScreen(manager, step.profile,
                onLinkedMedia = { flow.navigate(Step.Sync(step.profile, step)) },
                onBack = { flow.navigate(Step.Index) },
                onAdd = { flow.navigate(Step.Login(null)) },
                onSelect = { if (it == null) flow.providers(step) else flow.navigate(Step.Settings(it)) },
                onRemove = { prompt ->
                    flow.navigate(Step.Index)
                    flow.requestRemoval(step.profile, prompt)
                })
        }
        return
    }
    val sheet = (step as? Step.Login)?.takeIf { LocalShellCompact.current }
    val page = if (sheet == null) step else Step.Index
    val list = rememberLazyListState()
    var discovery by remember(step) { mutableStateOf<ServerView?>(null) }
    var matching by remember(step) { mutableStateOf<ImportMatch?>(null) }
    fun back() {
        when {
            discovery != null -> discovery = null
            matching != null -> matching = null
            flow.confirmation != null -> flow.confirmation = null
            sources && step == Step.Index && flow.idle -> sources = false
            else -> flow.back(discard)
        }
    }
    if (sources && page == Step.Index) ShelfDetail(::back, blocksRail = false)
    if (LocalNavigationEventDispatcherOwner.current != null) {
        NavigationBackHandler(state = rememberNavigationEventState(ServersPage), onBackCompleted = ::back)
    }
    LaunchedEffect(step, sources, flow.error, flow.notice) {
        list.scrollToItem(0)
        if (flow.idle && sheet == null) backFocus.focusAfterLayout()
    }
    Box(
        Modifier.fillMaxSize().imePadding().onPreviewKeyEvent {
            if (it.type == KeyEventType.KeyDown && it.key == Key.Escape) {
                back()
                true
            } else false
        },
        contentAlignment = Alignment.TopStart,
    ) {
        Column(Modifier.fillMaxSize()) {
            SettingsDetailHeader(
                stringResource(when {
                    page == Step.Index && sources -> Res.string.sync_sources_title
                    page == Step.Index || (page == Step.Providers && !LocalShellCompact.current) -> Res.string.home_sources_title
                    page is Step.Login && page.profile == null -> Res.string.stitch_settings_server_add
                    else -> page.title
                }),
                stringResource(if (page == Step.Index && !sources) Res.string.server_back else Res.string.server_up),
                ::back, Modifier.focusRequester(backFocus).testTag("serverBack"), enabled = flow.idle && sheet == null,
                denseTitle = sources && page == Step.Index,
                action = if (page != Step.Index) null else ({
                    val compact = LocalShellCompact.current
                    val add = { flow.navigate(Step.Login(null)) }
                    if (compact && !sources) StitchTextButton(add, Modifier.testTag("serverAddTop"),
                        enabled = flow.idle && sheet == null, contentPadding = PaddingValues(horizontal = 8.dp)) {
                        StitchIcon(Glyph.Plus, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(Res.string.stitch_settings_add), style = MaterialTheme.typography.labelMedium)
                    } else SettingsAction(stringResource(if (compact) Res.string.source_add_compact
                        else Res.string.stitch_settings_server_add), "serverAddTop", if (compact) null else Glyph.Plus,
                        filled = compact, condensed = compact, enabled = flow.idle && sheet == null, click = add)
                }),
            )
            if (sheet == null) flow.busy?.let {
                Text(stringResource(it), Modifier.padding(horizontal = Gutter).semantics { liveRegion = LiveRegionMode.Polite })
            }
            if (!flow.idle && sheet == null) BusyBar(Modifier.fillMaxWidth())
            val contentWidth = when {
                !LocalShellCompact.current && (page == Step.Index || page == Step.Providers || page is Step.Login) ->
                    DesktopSettingsMaxWidth
                page == Step.Index -> 768.dp
                else -> 672.dp
            }
            LazyColumn(
                Modifier.weight(1f).widthIn(max = contentWidth).fillMaxWidth().testTag("serverList")
                    .background(pageColor(if (page == Step.Index && !sources && LocalShellCompact.current)
                        MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceContainerLowest)),
                state = list,
                contentPadding = PaddingValues(if (LocalShellCompact.current) 16.dp else 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (sheet == null) (flow.error ?: flow.notice)?.let { message ->
                    item {
                        Text(stringResource(message),
                            Modifier.testTag("serverNotice").semantics { liveRegion = LiveRegionMode.Polite },
                            color = if (flow.error == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                    }
                }
                when (val step = page) {
                    is Step.Sync, is Step.Settings -> Unit
                    Step.Providers -> item { DataSettings() }
                    Step.Index -> {
                        item(key = "serverAccounts") { ServerAccounts(flow, sources) { sources = true } }
                        item { serverPermissions() }
                    }
                    is Step.Login -> item(key = "login") { SignIn(step.profile, flow) }
                    is Step.Browse -> {
                        item {
                            ProfileLabel(step.profile)
                            StitchTextButton({ flow.start(Res.string.server_loading) { flow.browse(step.profile) } }, enabled = flow.idle) {
                                Text(stringResource(Res.string.server_refresh))
                            }
                            if (step.views.isEmpty()) Text(stringResource(Res.string.server_no_libraries))
                            if (home != null) {
                                val files = LocalSources.current.files
                                StitchOutlinedButton({
                                    flow.start(Res.string.backup_reading, responseError = Res.string.server_history_invalid) {
                                        val document = files.open() ?: return@start
                                        flow.navigate(Step.Events(step, manager.previewEvents(step.profile, document)))
                                    }
                                }, Modifier.testTag("serverHistory"), enabled = flow.idle) {
                                    Text(stringResource(Res.string.server_history))
                                }
                                Text(stringResource(Res.string.server_history_format, step.profile.kind.name,
                                    step.profile.serverId, step.profile.userId), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        items(step.views) { view -> LibraryActions(step, view, flow) { discovery = view } }
                    }
                    is Step.Events -> {
                        item {
                            ProfileLabel(step.source.profile)
                            Text(stringResource(Res.string.server_history_hint, step.review.skipped))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                                StitchButton({
                                    val selected = step.selected.keys.toSet()
                                    flow.start(Res.string.server_saving) {
                                        step.expired = true
                                        manager.importEvents(step.source.profile, step.review, selected)
                                        flow.navigate(step.source)
                                        flow.notice = Res.string.server_results
                                    }
                                }, Modifier.testTag("serverApplyHistory"),
                                    enabled = flow.idle && !step.expired && step.selected.isNotEmpty()) {
                                    Text(stringResource(Res.string.server_apply, step.selected.size))
                                }
                                StitchTextButton({ flow.navigate(step.source) }, enabled = flow.idle) {
                                    Text(stringResource(Res.string.cancel_label))
                                }
                            }
                        }
                        items(step.review.events, key = { it.id }) { event ->
                            val kind = stringResource(when (event.kind) {
                                MediaKind.MUSIC -> Res.string.server_track
                                MediaKind.MOVIE -> Res.string.server_movie
                                else -> Res.string.server_series
                            })
                            StitchChoice(event.id in step.selected, {
                                if (step.selected.remove(event.id) == null) step.selected[event.id] = true
                            }, { Text("$kind · ${event.date} · ${event.title} · ${event.id}") },
                                Modifier.heightIn(min = 48.dp), enabled = flow.idle && !step.expired)
                        }
                    }
                    is Step.Review -> {
                        item { ReviewHeader(step, flow, discard) }
                        items(step.visible) { row -> MatchCard(row, step, flow.idle && !step.needsRefresh) { matching = row } }
                        item { ReviewFooter(step, flow, discard) }
                    }
                    is Step.Receipt -> item { Receipt(step, flow) }
                }
            }
        }
    }
    if (sheet != null) {
        val dismiss = { if (flow.idle) flow.navigate(Step.Index) }
        ServerAccessSheet(sheet.profile == null, flow.idle, flow.busy ?: flow.error, dismiss) {
            SignIn(sheet.profile, flow)
        }
    }
    if (step is Step.Browse) discovery?.let { view ->
        ServerDiscovery(manager, step.profile, view, dismiss = { discovery = null }) { offset ->
            discovery = null
            flow.preview(step, view, offset, discovery = true)
        }
    }
    if (step is Step.Review) matching?.let { row ->
        LocalMatchDialog(manager, row.item, dismiss = { matching = null }) { result ->
            step.choices[row.item] = ImportChoice(row.item, result.id, row, manual = result)
            matching = null
        }
    }
    flow.confirmation?.let { request ->
        StitchAlertDialog(
            scrollBody = false,
            onDismissRequest = { flow.confirmation = null },
            text = { Text(request.message, Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = {
                StitchButton({ flow.confirmation = null; request.confirm() }, Modifier.testTag("serverConfirm")) {
                    Text(stringResource(request.action))
                }
            },
            dismissButton = {
                StitchTextButton({ flow.confirmation = null }, Modifier.testTag("serverCancel")) { Text(stringResource(Res.string.cancel_label)) }
            },
        )
    }
}

@Composable
internal fun ProfileLabel(profile: ServerProfile) {
    val colors = MaterialTheme.colorScheme
    Row(horizontalArrangement = Arrangement.spacedBy(Gap), verticalAlignment = Alignment.CenterVertically) {
        SourceBadge(profile.kind.mark, LocalShellCompact.current)
        Column(Modifier.weight(1f)) {
            Text(profile.name, style = MaterialTheme.typography.titleMedium)
            Text(profile.kind.label + " · " + profile.username, style = MaterialTheme.typography.bodyMedium)
            Text(profile.baseUrl, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun ServerAccounts(flow: ServerFlow, sources: Boolean, openSources: () -> Unit) {
    var attempt by remember { mutableIntStateOf(0) }
    val accounts = remember(flow, attempt) {
        combine(flow.manager.profiles, flow.manager.connected) { profiles, connected -> Accounts(profiles, connected) }
            .catch { emit(Accounts(emptyList(), emptySet(), failed = true)) }
    }.collectAsState(null).value
    Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
        val showSources = LocalShellCompact.current && LocalSettingsHome.current?.servers === flow.manager
        if (sources) CompactSources(flow.idle) { flow.providers(Step.Index) }
        if (accounts == null) {
            BusyBar(Modifier.fillMaxWidth())
            return@Column
        }
        if (accounts.failed) {
            Text(stringResource(Res.string.server_load_failed), color = MaterialTheme.colorScheme.error)
            StitchOutlinedButton({ attempt++ }) { Text(stringResource(Res.string.server_retry)) }
            return@Column
        }
        SettingsSection(Res.string.server_title) {
            if (accounts.profiles.isEmpty()) Text(stringResource(Res.string.server_empty), Modifier.padding(16.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            for ((index, profile) in accounts.profiles.withIndex()) {
                if (index > 0) HorizontalDivider()
                key(profile.id) {
                    val active = profile.id in accounts.connected
                    if (sources) {
                        val duplicate = accounts.profiles.any { it.id != profile.id && it.name == profile.name }
                        CompactServerSource(profile, active, duplicate, flow.idle) {
                            flow.navigate(Step.Settings(profile))
                        }
                    } else ServerAccount(flow, profile, active)
                }
            }
            if (!sources) {
                HorizontalDivider()
                SettingsEntry(stringResource(Res.string.stitch_settings_server_add), "serverAdd", glyph = Glyph.Plus,
                    trailing = Glyph.Plus, enabled = flow.idle) { flow.navigate(Step.Login(null)) }
            }
        }
        if (sources) return@Column
        if (showSources) {
            CompactProviderIndex(flow.idle, openSources) { flow.providers(Step.Index) }
        } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { ProviderOverview() }
        SettingsSection(Res.string.stitch_settings_source_policy) {
            if (accounts.profiles.isEmpty()) Text(stringResource(Res.string.stitch_settings_source_log_empty),
                Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall)
            for ((index, profile) in accounts.profiles.withIndex()) {
                if (index > 0) HorizontalDivider()
                SettingsEntry(profile.name + " · " + profile.username, "serverPolicy-" + profile.id,
                    stringResource(Res.string.stitch_settings_source_checks), Glyph.Clock, enabled = flow.idle) {
                    flow.navigate(Step.Settings(profile))
                }
                HorizontalDivider()
                SettingsEntry(stringResource(Res.string.stitch_settings_sync_log), "serverLogs-" + profile.id,
                    glyph = Glyph.Refresh, enabled = flow.idle) { flow.navigate(Step.Sync(profile, logs = true)) }
            }
        }
    }
}

@Composable
private fun CompactServerSource(
    profile: ServerProfile, active: Boolean, duplicate: Boolean, enabled: Boolean, open: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().testTag("source-" + profile.id).settingsRowAction(enabled, open).padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        SourceBadge(profile.kind.mark, compact = true)
        Column(Modifier.weight(1f)) {
            Text(profile.name, style = MaterialTheme.typography.titleMedium)
            if (duplicate) Text(profile.username + " · " + profile.baseUrl.substringAfter("://"),
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            Text(stringResource(if (active) Res.string.source_directions else Res.string.server_inactive),
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        StitchIcon(Glyph.ChevronRight, Modifier.size(18.dp), colors.onSurfaceVariant)
    }
}

private fun ServerFlow.requestRemoval(profile: ServerProfile, prompt: String) {
    confirmation = ConfirmationRequest(prompt, Res.string.server_remove) {
        start(Res.string.server_saving, vaultError = Res.string.server_cleanup_vault) {
            manager.remove(profile)
            notice = Res.string.server_removed_notice
        }
    }
}

@Composable
private fun ServerAccount(flow: ServerFlow, profile: ServerProfile, active: Boolean) {
    val compact = LocalShellCompact.current
    val account = profile.name + " · " + profile.username + " · " + profile.baseUrl
    val prompt = stringResource(Res.string.server_remove_prompt, account)
    val signOut = stringResource(Res.string.server_signout_prompt, account)
    val signOutAction = if (active) Res.string.server_signout else Res.string.server_clear_local
    fun logout() {
        flow.confirmation = ConfirmationRequest(signOut, signOutAction) {
            flow.start(Res.string.server_signing_out, vaultError = Res.string.server_cleanup_vault) {
                flow.manager.signOut(profile)
                flow.notice = Res.string.server_signout_notice
            }
        }
    }
    fun remove() = flow.requestRemoval(profile, prompt)
    val settings = { flow.navigate(Step.Settings(profile)) }
    val accessLabel = stringResource(if (active) Res.string.server_browse else Res.string.server_signin)
    val accessTag = (if (active) "serverBrowse-" else "serverLogin-") + profile.id
    fun access() {
        if (active) flow.start(Res.string.server_loading) { flow.browse(profile) }
        else flow.navigate(Step.Login(profile))
    }
    fun sync() { flow.navigate(Step.Sync(profile)) }
    if (compact) {
        SourceSummary(flow.manager, profile, active, flow.idle, onClick = settings, trailing = {
            Box {
                var expanded by remember { mutableStateOf(false) }
                val label = stringResource(Res.string.stitch_settings_source_more) + " · " + profile.name + " · " + profile.username
                StitchIconButton({ expanded = true }, Modifier.testTag("serverMore-" + profile.id)
                    .semantics { contentDescription = label }, enabled = flow.idle) { StitchIcon(Glyph.More) }
                StitchMenu(expanded, { expanded = false }) {
                    StitchMenuItem({ Text(accessLabel) },
                        { expanded = false; access() }, Modifier.testTag(accessTag))
                    StitchMenuItem({ Text(stringResource(Res.string.server_sync)) },
                        { expanded = false; sync() }, Modifier.testTag("serverSync-" + profile.id))
                    StitchMenuItem({ Text(stringResource(Res.string.settings_action)) },
                        { expanded = false; settings() }, Modifier.testTag("serverSettings-" + profile.id))
                    HorizontalDivider()
                    StitchMenuItem({ Text(stringResource(signOutAction)) },
                        { expanded = false; logout() }, Modifier.testTag("serverSignOut-" + profile.id))
                    StitchMenuItem({ Text(stringResource(Res.string.server_remove), color = MaterialTheme.colorScheme.error) },
                        { expanded = false; remove() }, Modifier.testTag("serverRemove-" + profile.id))
                }
            }
        })
    } else {
        SourceSummary(flow.manager, profile, active, flow.idle, onClick = settings)
        FlowRow(Modifier.fillMaxWidth().padding(start = 48.dp, end = 12.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsAction(accessLabel, accessTag, enabled = flow.idle, click = ::access)
            SettingsAction(stringResource(Res.string.server_sync), "serverSync-" + profile.id, enabled = flow.idle, click = ::sync)
            SettingsAction(stringResource(Res.string.settings_action), "serverSettings-" + profile.id,
                enabled = flow.idle, click = settings)
            SettingsAction(stringResource(signOutAction), "serverSignOut-" + profile.id, enabled = flow.idle, click = ::logout)
            StitchTextButton(::remove, Modifier.testTag("serverRemove-" + profile.id).heightIn(min = 32.dp), enabled = flow.idle,
                contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text(stringResource(Res.string.server_remove), color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun SignIn(profile: ServerProfile?, flow: ServerFlow) {
    ServerAccess(profile, flow.idle, dismiss = { flow.navigate(Step.Index) }) { kind, name, address, username, submitted ->
        flow.start(Res.string.server_connecting) {
            val signedIn = if (profile == null) {
                flow.manager.login(kind, name, address, username, submitted)
            } else {
                flow.manager.reconnect(profile, submitted)
                profile
            }
            // A failed library listing must not send the user back through authentication.
            flow.navigate(Step.Index)
            flow.browse(signedIn)
        }
    }
}

@Composable
private fun LibraryActions(source: Step.Browse, view: ServerView, flow: ServerFlow, discover: () -> Unit) {
    val offset = view.resumeOffset
    SettingsPanel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Gutter), verticalArrangement = Arrangement.spacedBy(Gap)) {
            Text(view.name, style = MaterialTheme.typography.titleMedium)
            if (view.music) Text(stringResource(Res.string.server_music_hint), style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                if (offset != null && offset > 0) {
                    StitchButton({ flow.preview(source, view, offset) }, Modifier.testTag("serverResume-" + view.id),
                        enabled = flow.idle) { Text(stringResource(Res.string.server_resume, offset + 1)) }
                }
                StitchOutlinedButton({ flow.preview(source, view, 0) }, Modifier.testTag("serverView-" + view.id),
                    enabled = flow.idle) {
                    Text(stringResource(if (offset != null) Res.string.server_restart else Res.string.server_preview))
                }
                StitchTextButton(discover, Modifier.testTag("serverDiscover-" + view.id), enabled = flow.idle) {
                    Text(stringResource(Res.string.server_discovery))
                }
            }
        }
    }
}

@Composable
private fun PageRange(review: Step.Review) {
    val start = review.offset + 1
    val end = review.page.nextOffset ?: (review.offset + review.page.rows.size)
    val total = review.page.total
    val text = when {
        review.page.rows.isEmpty() -> review.view.name
        total != null -> stringResource(Res.string.server_page_total, review.view.name, start, end, total)
        else -> stringResource(Res.string.server_page, review.view.name, start, end)
    }
    Text(text, Modifier.testTag("serverRange"), style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun ReviewHeader(review: Step.Review, flow: ServerFlow, discard: String) {
    Column(verticalArrangement = Arrangement.spacedBy(Gap)) {
        ProfileLabel(review.source.profile)
        PageRange(review)
        if (review.needsRefresh && flow.idle) {
            Text(stringResource(Res.string.server_refresh_required), Modifier.testTag("serverRefreshRequired"),
                color = MaterialTheme.colorScheme.error)
        } else {
            Text(stringResource(if (review.discovery) Res.string.server_discovery_manual else Res.string.server_preview_hint))
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
            StitchTextButton({
                flow.leaveReview(review, discard) { flow.preview(review.source, review.view, review.offset, review.discovery) }
            }, Modifier.testTag("serverRefresh"), enabled = flow.idle) { Text(stringResource(Res.string.server_refresh)) }
            StitchTextButton({ review.choices.clear() }, Modifier.testTag("serverSkipAll"),
                enabled = flow.idle && !review.needsRefresh && review.choices.isNotEmpty()) { Text(stringResource(Res.string.server_skip_all)) }
            if (!review.discovery) StitchTextButton({
                review.choices.clear()
                review.choices.putAll(review.defaults)
            }, enabled = flow.idle && !review.needsRefresh && review.choices.toMap() != review.defaults) {
                Text(stringResource(Res.string.server_select_default))
            }
        }
        if (review.visible.isEmpty()) Text(stringResource(Res.string.server_empty_page))
    }
}

@Composable
private fun MatchCard(row: ImportMatch, review: Step.Review, enabled: Boolean, findLocal: () -> Unit) {
    val item = row.item
    val selected = review.choices[item]
    val matchLabel = if (selected?.manual != null) Res.string.server_manual else when (row.match) {
        MatchKind.CONFLICT -> Res.string.server_conflict
        MatchKind.LINKED -> Res.string.server_linked
        MatchKind.EXTERNAL -> Res.string.server_external
        MatchKind.SUGGESTED -> Res.string.server_suggested
        MatchKind.AMBIGUOUS -> Res.string.server_ambiguous
        MatchKind.NEW -> Res.string.server_unmatched
    }
    val heading = stringResource(when (item.kind) {
        MediaKind.MOVIE -> Res.string.server_movie
        MediaKind.MUSIC -> Res.string.server_track
        else -> Res.string.server_series
    })
    Surface(Modifier.fillMaxWidth().testTag("serverRow-" + item.id), shape = PanelShape,
        color = if (selected == null) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.primaryContainer) {
        Column(Modifier.padding(Gutter), verticalArrangement = Arrangement.spacedBy(Gap)) {
            Text(listOfNotNull(heading, item.year, stringResource(matchLabel)).joinToString(" · "),
                style = MaterialTheme.typography.labelLarge)
            Text(item.title, style = MaterialTheme.typography.titleMedium)
            item.track?.let { track ->
                Text(listOfNotNull(
                    track.artist.takeIf { it.isNotBlank() }, track.collaborators.joinToString(", ").takeIf { it.isNotEmpty() },
                    track.album.takeIf { it.isNotEmpty() }, track.albumArtist.takeIf { it.isNotEmpty() && it != track.artist },
                    track.disc?.let { stringResource(Res.string.server_disc, it) },
                    track.number?.let { stringResource(Res.string.server_number, it) },
                ).joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
            }
            val status = serverStatus(item.played, item.favorite, item.positionTicks)
            if (status.isNotEmpty()) Text(stringResource(Res.string.server_remote, status),
                style = MaterialTheme.typography.bodySmall)
            if (item.externalIds.isNotEmpty()) Text(item.externalIds.entries.joinToString(" · ") { it.key + " " + it.value },
                style = MaterialTheme.typography.bodySmall)
            if (row.match == MatchKind.CONFLICT) {
                Text(stringResource(if (item.track == null) Res.string.server_conflict_hint else Res.string.server_music_conflict), Modifier.testTag("serverConflict-" + item.id),
                    color = MaterialTheme.colorScheme.error)
                return@Column
            }
            selected?.manual?.let {
                Text(stringResource(Res.string.server_manual_target, it.displayLabel()),
                    Modifier.testTag("serverTarget-" + item.id).semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.titleSmall)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                val fixed = row.match == MatchKind.LINKED || row.match == MatchKind.EXTERNAL
                for (candidate in if (fixed) row.candidates.take(1) else row.candidates) {
                    val suffix = candidate.id.takeLast(8).takeIf { row.candidates.size > 1 }
                    val label = listOfNotNull(candidate.title, candidate.year, suffix).joinToString(" · ")
                    val target = if (row.match == MatchKind.LINKED) Res.string.server_refresh_target else Res.string.server_target
                    StitchChoice(selected?.localId == candidate.id,
                        { review.choices[item] = ImportChoice(item, candidate.id, row) },
                        { Text(stringResource(target, label)) },
                        Modifier.testTag("serverMatch-" + item.id + "-" + candidate.id), enabled = enabled)
                }
                if (row.match != MatchKind.LINKED) {
                    StitchChoice(selected != null && selected.localId == null,
                        { review.choices[item] = ImportChoice(item, null, row) },
                        { Text(stringResource(Res.string.server_new)) },
                        Modifier.testTag("serverCreate-" + item.id), enabled = enabled)
                }
                StitchChoice(selected == null, { review.choices.remove(item) },
                    { Text(stringResource(Res.string.server_skip)) },
                    Modifier.testTag("serverSkip-" + item.id), enabled = enabled)
                if (row.match != MatchKind.LINKED) {
                    StitchTextButton(findLocal, Modifier.testTag("serverFind-" + item.id), enabled = enabled) {
                        Text(stringResource(Res.string.server_find))
                    }
                }
            }
        }
    }
}

private fun LocalMatch.displayLabel() = listOfNotNull(title, year, id.takeLast(8)).joinToString(" · ")

@Composable
private fun LocalMatchDialog(
    manager: ServerManager,
    item: RemoteItem,
    dismiss: () -> Unit,
    select: (LocalMatch) -> Unit,
) {
    val queryState = rememberTextFieldState()
    val query = queryState.text.toString()
    val focus = remember { FocusRequester() }
    Dialog(onDismissRequest = dismiss) {
        StitchDialogSurface(Modifier.widthIn(max = 520.dp).imePadding(), shape = PanelShape) {
            Column(Modifier.padding(Gutter), verticalArrangement = Arrangement.spacedBy(Gap)) {
                Text(item.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                StitchSearch(queryState, stringResource(Res.string.server_find),
                    Modifier.fillMaxWidth().testTag("serverLocalQuery").focusRequester(focus))
                LaunchedEffect(focus) { focus.requestFocus() }
                val term = query.trim()
                if (term.isEmpty()) {
                    Text(stringResource(Res.string.server_find_hint))
                } else key(term) {
                    val hits = remember(manager, item.kind) {
                        flow {
                            delay(150)
                            emit(manager.findLocal(item.kind, term))
                        }
                    }
                    Box(Modifier.weight(1f, fill = false).heightIn(max = 400.dp)) {
                        RecordFeed(hits) { matches ->
                            if (matches.isEmpty()) Text(stringResource(Res.string.shelf_no_results))
                            LazyColumn {
                                items(matches, key = { it.id }) { match ->
                                    StitchOutlinedButton({ select(match) },
                                        Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("serverResult-" + match.id)) {
                                        Text(match.displayLabel())
                                    }
                                }
                                if (matches.size == 25) item { Text(stringResource(Res.string.server_find_limit)) }
                            }
                        }
                    }
                }
                StitchTextButton(dismiss, Modifier.testTag("serverFindCancel")) { Text(stringResource(Res.string.cancel_label)) }
            }
        }
    }
}

@Composable
private fun ImportCounts(created: Int, linked: Int, refreshed: Int, skipped: Int) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
        Text(stringResource(Res.string.server_new_count, created))
        Text(stringResource(Res.string.server_linked_count, linked))
        Text(stringResource(Res.string.server_refreshed_count, refreshed))
        Text(stringResource(Res.string.server_skip_count, skipped))
    }
}

@Composable
private fun ReviewFooter(review: Step.Review, flow: ServerFlow, discard: String) {
    val selected = review.choices.values
    val create = selected.count { it.localId == null }
    val refresh = review.page.rows.count { it.match == MatchKind.LINKED && it.item in review.choices }
    Column(verticalArrangement = Arrangement.spacedBy(Gap)) {
        ImportCounts(create, selected.size - create - refresh, refresh, review.visible.size - selected.size)
        if (review.canFinish) {
            val prompt = stringResource(Res.string.server_finish_prompt, review.source.profile.name, review.view.name)
            StitchOutlinedButton({
                flow.confirmation = ConfirmationRequest(prompt, Res.string.server_finish_empty) {
                    flow.applyPage(review, finishOnly = true)
                }
            }, Modifier.testTag("serverFinishEmpty"), enabled = flow.idle && !review.needsRefresh) {
                Text(stringResource(Res.string.server_finish_empty))
            }
        } else {
            StitchButton({ flow.applyPage(review) }, Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("serverApply"),
                enabled = flow.idle && !review.needsRefresh && selected.isNotEmpty()) {
                Text(stringResource(Res.string.server_apply, selected.size))
            }
        }
        if (!review.discovery) review.page.nextOffset?.let { offset ->
            StitchTextButton({
                flow.leaveReview(review, discard) { flow.preview(review.source, review.view, offset) }
            }, Modifier.testTag("serverSkipPage"), enabled = flow.idle && !review.needsRefresh) {
                Text(stringResource(Res.string.server_skip_page))
            }
            Text(stringResource(Res.string.server_skip_hint), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Receipt(receipt: Step.Receipt, flow: ServerFlow) {
    val review = receipt.review
    val result = receipt.result
    Column(Modifier.testTag("serverReceipt"), verticalArrangement = Arrangement.spacedBy(Gap)) {
        ProfileLabel(review.source.profile)
        PageRange(review)
        ImportCounts(result.created, result.linked, result.refreshed, review.visible.size - review.choices.size)
        if (!review.discovery) review.page.nextOffset?.let { offset ->
            Text(stringResource(Res.string.server_saved_position, offset + 1), style = MaterialTheme.typography.bodySmall)
            StitchButton({ flow.preview(receipt.source, receipt.view, offset) }, Modifier.testTag("serverNext"), enabled = flow.idle) {
                Text(stringResource(Res.string.server_next))
            }
        }
        StitchOutlinedButton({ flow.navigate(Step.Index) }, Modifier.testTag("serverDone"), enabled = flow.idle) {
            Text(stringResource(Res.string.server_finish))
        }
    }
}

@Composable
internal fun serverStatus(played: Boolean?, favorite: Boolean?, ticks: Long?): String =
    listOfNotNull(
        played?.let { stringResource(if (it) Res.string.server_status_played else Res.string.server_status_unplayed) },
        favorite?.let { stringResource(if (it) Res.string.server_status_favorite else Res.string.server_status_not_favorite) },
        ticks?.takeIf { it > 0L }?.let { stringResource(Res.string.server_status_position, comparisonTime(it)) },
    ).joinToString(" · ")
