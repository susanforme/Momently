package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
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
import app.momently.media.SearchFilter

internal enum class ShellPage { Library, Records, Search, Settings }
private enum class Utility { Backup, Servers, Manage, ManageAll }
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
    var returnFromSearch by rememberSaveable { mutableStateOf(ShellPage.Library) }
    var category by rememberSaveable { mutableStateOf(MediaKind.MOVIE) }
    var pendingId by rememberSaveable { mutableStateOf<String?>(null) }
    val pages = rememberSaveableStateHolder()
    // Keep private browsing state across tab switches, outside saved state and scoped to this library.
    val query = remember(library) { TextFieldState() }
    var filter by remember(library) { mutableStateOf(SearchFilter()) }
    var logKind by remember(library) { mutableStateOf<MediaKind?>(null) }
    var period by remember(library) { mutableStateOf(ActivityPeriod()) }
    val shelves = remember(library) { ShelfSession() }
    val searchFocus = remember { FocusRequester() }
    val firstTab = remember { FocusRequester() }
    val openServers = { utility = Utility.Servers }
    val openBackup = { utility = Utility.Backup }

    val settingsHome = remember(servers, library.backup) { SettingsHome(servers, library.backup) }
    val overlay = remember(library) { ShelfOverlay() }
    val navigation = remember(utility) { DetailNavigation() }
    fun visit(destination: ShellPage) {
        if (!navigation.enabled) return
        utility = null
        if (destination == ShellPage.Search) {
            if (page == ShellPage.Search) searchFocus.requestFocus()
            else returnFromSearch = page
        }
        page = destination
    }
    fun select(kind: MediaKind, id: String? = null) {
        if (!navigation.enabled) return
        utility = null
        category = kind
        pendingId = id
        page = ShellPage.Library
    }
    fun back() {
        page = if (page == ShellPage.Search) returnFromSearch else ShellPage.Library
    }

    WithMetadata(library.enrichment, files, vault) {
        val receipt = remember(library) { AddReceipt() }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainerLowest) {
            BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
                val compact = maxWidth < 840.dp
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
                        if (overlay.close != null || utility != null || it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when {
                            page == ShellPage.Library && it.key == Key.F && (it.isCtrlPressed || it.isMetaPressed) -> {
                                val target = shelves.focus ?: return@onPreviewKeyEvent false
                                target.requestFocus()
                            }
                            it.key == Key.K && (it.isCtrlPressed || it.isMetaPressed) -> visit(ShellPage.Search)
                            it.key == Key.Escape && page != ShellPage.Library -> back()
                            else -> return@onPreviewKeyEvent false
                        }
                        true
                    }) {
                        if (showBar) {
                            DesktopBar(page, search = if (navigation.enabled && overlay.close == null && utility != Utility.Manage) ({ visit(ShellPage.Search) }) else null)
                            HorizontalDivider()
                        }
                        // A selection started inside a shelf remains a full-window task.
                        // Settings destinations retain the rail or the bottom tab bar.
                        if (utility == Utility.Manage) {
                            ManagementScreen(library.management, category) { utility = null }
                            return@Column
                        }
                        Row(Modifier.weight(1f).fillMaxWidth()) {
                            if (!compact) {
                                ModalRail(overlay.close) {
                                    ShellRail(page, category, firstTab, ::visit) { select(it) }
                                }
                                LaunchedEffect(page) {
                                    if (page == ShellPage.Library && pendingId == null) firstTab.requestFocus()
                                }
                            }
                            Column(Modifier.weight(1f).fillMaxHeight()) {
                                Box(Modifier.weight(1f).fillMaxWidth()) {
                                    when (page) {
                                        ShellPage.Settings -> when (utility) {
                                            Utility.Servers -> ServerScreen(servers, serverPermissions) { utility = null }
                                            Utility.Backup -> BackupScreen(library.backup, files) { utility = null }
                                            Utility.ManageAll -> ManagementScreen(library.management, null) { utility = null }
                                            else -> AppearanceScreen(::back, openServers, openBackup, library.enrichment)
                                        }
                                        ShellPage.Records -> ActivityTimeline(
                                            library, period, { period = it }, ::back, logKind, { logKind = it },
                                        ) { select(it.kind, it.id) }
                                        ShellPage.Search -> LibrarySearch(
                                            library, query, filter, { filter = it }, searchFocus, ::back,
                                        ) { select(it.kind, it.id) }
                                        ShellPage.Library -> pages.SaveableStateProvider(category.name) {
                                            val request = pendingId?.let { OpenEntry(it) { pendingId = null } }
                                            when (category) {
                                                MediaKind.MOVIE -> RecordFeed(library.movies.entries) {
                                                    MovieShelf(library.movies, it, request)
                                                }
                                                MediaKind.GAME -> GameShelf(library.games, request)
                                                MediaKind.SERIES -> SeriesShelf(library.series, request)
                                                MediaKind.MUSIC -> MusicShelf(library.music, request)
                                            }
                                        }
                                    }
                                }
                                AddNotice(library, receipt, Modifier.align(androidx.compose.ui.Alignment.CenterHorizontally)) { select(it.kind, it.id) }
                            }
                        }
                        if (compact && overlay.close == null) {
                            HorizontalDivider()
                            BottomTabs(page, ::visit)
                        }
                    }
                }
            }
        }
    }
}
