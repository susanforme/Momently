package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import app.momently.data.servers.TokenVault
import app.momently.data.servers.openServers
import app.momently.media.MediaKind
import app.momently.media.MediaLibrary

internal enum class ShellPage { Library, Stats, Settings }
private enum class Utility { Backup, Servers, Manage, ManageAll, Matching }
private object ShellBack : NavigationEventInfo()

internal val LocalShellCompact = compositionLocalOf { false }
internal val LocalOrganize = compositionLocalOf<((Boolean) -> Unit)?> { null }
private val LocalCategories = compositionLocalOf<@Composable () -> Unit> { {} }

@Composable
internal fun ShellCategories() = LocalCategories.current()

@Composable
fun App(
    library: MediaLibrary,
    files: BackupFiles,
    serverPermissions: @Composable () -> Unit = {},
    vault: TokenVault? = null,
    schedule: (Boolean) -> Unit = {},
) {
    val scheduler by rememberUpdatedState(schedule)
    val servers = remember(library, vault) { openServers(library.servers, vault) { scheduler(it) } }
    LaunchedEffect(servers) { servers.maintain() }
    val onVaultSchedule = library.backup.vault?.let { rememberVaultTimer(it) } ?: LocalVaultSchedule.current
    DisposableEffect(servers) { onDispose { servers.close() } }

    var utility by rememberSaveable { mutableStateOf<Utility?>(null) }
    var page by rememberSaveable { mutableStateOf(ShellPage.Library) }
    var category by rememberSaveable { mutableStateOf(MediaKind.MOVIE) }
    var pendingId by rememberSaveable { mutableStateOf<String?>(null) }
    val pages = rememberSaveableStateHolder()
    // Keep private browsing state across tab switches, outside saved state and scoped to this library.
    val history = rememberSearchHistory(library.searchHistory)
    val search = remember(library) { LibrarySearchSession(history) }
    var statsBack by remember(library) { mutableStateOf<(() -> Unit)?>(null) }
    var statsPeriod by remember(library) { mutableStateOf(currentStatsMonth()) }
    val shelves = remember(library) { ShelfSession() }
    val firstTab = remember { FocusRequester() }
    val openServers = { utility = Utility.Servers }
    val openBackup = { utility = Utility.Backup }

    val settingsHome = remember(servers, library.backup) { SettingsHome(servers, library.backup) }
    val overlay = remember(library) { ShelfOverlay() }
    val navigation = remember(utility) { DetailNavigation() }
    fun visit(destination: ShellPage) {
        if (!navigation.enabled) return
        overlay.leavePage()
        utility = null
        search.close()
        if (page == ShellPage.Stats && destination == page) statsBack?.invoke()
        page = destination
    }
    fun select(kind: MediaKind, id: String? = null) {
        if (!navigation.enabled) return
        overlay.leavePage()
        utility = null
        category = kind
        pendingId = id
        page = ShellPage.Library
    }
    fun back() {
        if (page == ShellPage.Stats) statsBack?.let { it(); return }
        page = ShellPage.Library
    }

    WithMetadata(library.enrichment, files, vault, servers) {
        val receipt = remember(library) { AddReceipt() }
        PageSurface(Modifier.fillMaxSize()) {
            BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
                val windowWidth = maxWidth
                val compact = windowWidth < 840.dp
                val showBar = LocalDesktopWindow.current != null || !compact
                if (utility == null && page != ShellPage.Library && LocalNavigationEventDispatcherOwner.current != null) {
                    NavigationBackHandler(
                        state = rememberNavigationEventState(ShellBack),
                        onBackCompleted = ::back,
                    )
                }
                val categories = @Composable {
                    if (compact) CategoryStrip(category) { select(it) }
                }
                CompositionLocalProvider(
                    LocalLibrarySearch provides search,
                    LocalSettingsHome provides settingsHome,
                    LocalAddReceipt provides receipt,
                    LocalShelfOverlay provides overlay,
                    LocalMovieSources provides library.servers,
                    LocalOpenReview provides { profile, binding ->
                        settingsHome.review(profile, binding)
                        page = ShellPage.Settings
                        utility = Utility.Servers
                    },
                    LocalVaultSchedule provides onVaultSchedule,
                    LocalDetailNavigation provides navigation,
                    LocalShelfSession provides shelves,
                    LocalShellCompact provides compact, LocalCategories provides categories,
                    LocalOrganize provides { all -> utility = if (all) Utility.ManageAll else Utility.Manage },
                ) {
                    Column(Modifier.fillMaxSize().onPreviewKeyEvent {
                        if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        val shortcut = it.isCtrlPressed || it.isMetaPressed
                        if (it.key == Key.K && shortcut && navigation.enabled && utility != Utility.Manage) {
                            search.show()
                            return@onPreviewKeyEvent true
                        }
                        if (search.visible) {
                            if (page == ShellPage.Library && shortcut && it.key == Key.F && search.query.composition == null) {
                                shelves.focus?.let {
                                    search.close()
                                    search.returnTarget = it
                                    return@onPreviewKeyEvent true
                                }
                            }
                            return@onPreviewKeyEvent search.handle(it)
                        }
                        if (search.hit != null || overlay.close != null || utility != null) return@onPreviewKeyEvent false
                        when {
                            page == ShellPage.Library && it.key == Key.F && (it.isCtrlPressed || it.isMetaPressed) -> {
                                val target = shelves.focus ?: return@onPreviewKeyEvent false
                                target.requestFocus()
                            }
                            it.key == Key.Escape && page != ShellPage.Library -> back()
                            else -> return@onPreviewKeyEvent false
                        }
                        true
                    }) {
                        if (showBar) {
                            DesktopBar(page, search = if (navigation.enabled && utility != Utility.Manage) search::show else null)
                            HorizontalDivider()
                        }
                        // A selection started inside a shelf remains a full-window task.
                        // Settings destinations retain the rail or the bottom tab bar.
                        if (utility == Utility.Manage) {
                            ManagementScreen(library.management, category) { utility = null }
                            return@Column
                        }
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            val blocked = search.visible || search.hit != null
                            val guard = if (blocked) Modifier.clearAndSetSemantics {}.focusProperties { canFocus = false } else Modifier
                            Column(Modifier.fillMaxSize().focusRequester(search.origin).focusGroup().then(guard)
                                .behindPage(search.hit != null || compact && search.visible)) {
                                Row(Modifier.weight(1f).fillMaxWidth()) {
                                    if (!compact) {
                                        ModalRail(overlay.close.takeIf { overlay.blocksRail }) {
                                            ShellRail(page, category, firstTab, ::visit) { select(it) }
                                        }
                                        LaunchedEffect(page) {
                                            if (page == ShellPage.Library && pendingId == null) firstTab.requestFocus()
                                        }
                                    }
                                    Box(Modifier.weight(1f).fillMaxHeight()) {
                                        Box(Modifier.fillMaxSize().readingSurface(page != ShellPage.Library)) {
                                            when (page) {
                                                ShellPage.Settings -> when (utility) {
                                                    Utility.Servers -> ServerScreen(servers, serverPermissions) { utility = null }
                                                    Utility.Backup -> BackupScreen(library.backup, files) { utility = null }
                                                    Utility.ManageAll -> ManagementScreen(library.management, null) { utility = null }
                                                    Utility.Matching -> WorkMatchSettings(library, { search.preview(it) }) { utility = null }
                                                    else -> GameWorkspace {
                                                        AppearanceScreen(::back, openServers, openBackup, library.enrichment,
                                                            management = library.management, openMatching = { utility = Utility.Matching })
                                                    }
                                                }
                                                ShellPage.Stats -> ActivityStats(
                                                    library, statsPeriod, { statsPeriod = it },
                                                    registerBack = { statsBack = it },
                                                ) { search.preview(it) }
                                                ShellPage.Library -> pages.SaveableStateProvider(category.name) {
                                                    val request = pendingId?.let { OpenEntry(it) { pendingId = null } }
                                                    when (category) {
                                                        MediaKind.MOVIE -> RecordFeed(library.movies.entries) {
                                                            MovieShelf(library.movies, it, request)
                                                        }
                                                        MediaKind.GAME -> GameShelf(library.games, library.management, request)
                                                        MediaKind.SERIES -> SeriesShelf(library.series, request)
                                                        MediaKind.MUSIC -> MusicShelf(library.music, request)
                                                    }
                                                }
                                            }
                                        }
                                        val anchor = if (compact) Alignment.BottomCenter else Alignment.BottomEnd
                                        AddNotice(library, receipt, Modifier.align(anchor)) { select(it.kind, it.id) }
                                    }
                                }
                                if (compact && overlay.close == null) {
                                    HorizontalDivider()
                                    BottomTabs(page, ::visit)
                                }
                            }
                            SearchLayer(library, search, windowWidth)
                        }
                    }
                }
            }
        }
    }
}
