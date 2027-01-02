package app.momently

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.momently.media.*
import app.momently.resources.*
import kotlinx.datetime.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock

// The shelf distinguishes unknown store counters from explicit zeroes.
internal val Game.knownPlaytimeMinutes: Long?
    get() = totalMinutes.takeIf { holdings.isEmpty() || storeMinutes != null || manualMinutes > 0 }

private enum class ArchiveTab(val label: StringResource, val icon: Glyph) {
    Records(Res.string.archive_records, Glyph.Game),
    Analytics(Res.string.archive_analytics, Glyph.Stats),
    Personal(Res.string.archive_personal, Glyph.Library),
    Achievements(Res.string.achievements_view_tab, Glyph.Crown),
}

private enum class ArchiveTool(val label: StringResource, val tag: String, val icon: Glyph) {
    Sources(Res.string.metadata_sources, "metadataOpen", Glyph.Server),
    Cover(Res.string.metadata_cover, "artworkOpen", Glyph.Grid),
    Catalog(Res.string.catalog_title, "gameCatalogOpen", Glyph.Search),
}

@Composable
internal fun GameDetailPage(
    library: GameLibrary, management: LibraryManagement, game: Game, games: List<Game>, titles: GameTitles,
    close: () -> Unit, open: (Game) -> Unit,
) {
    val title = titles.display(game)
    val relations by library.relations.collectAsState(emptyList())
    val today = Clock.System.todayIn(TimeZone.currentSystemDefault())
    val archive = remember(game, games, relations, today) { gameArchive(game, games, relations, today) }
    val sources = LocalSources.current
    val screenshots = sources.store.screenshots
    var gallery by remember { mutableStateOf(false) }
    var shot by remember { mutableStateOf<Screenshot?>(null) }
    val showGallery: ((Screenshot?) -> Unit)? = if (screenshots == null) null else {
        { selected -> shot = selected; gallery = true }
    }
    var tabName by rememberSaveable { mutableStateOf(ArchiveTab.Records.name) }
    val tab = ArchiveTab.valueOf(tabName)
    val pages = rememberSaveableStateHolder()
    var tool by remember(game.id) { mutableStateOf<ArchiveTool?>(null) }
    val tools: @Composable () -> Unit = { ArchiveTools(library.catalog != null) { tool = it } }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var logging by rememberSaveable { mutableStateOf<String?>(null) }
    var sessionId by rememberSaveable { mutableStateOf<String?>(null) }
    var manageId by rememberSaveable { mutableStateOf<String?>(null) }
    var managing by rememberSaveable { mutableStateOf(false) }
    var removal by remember { mutableStateOf<Pair<Game, GameSession>?>(null) }
    val pad = if (LocalShellCompact.current) 16.dp else 24.dp
    fun log(owner: Game, session: GameSession? = null) {
        logging = owner.id
        sessionId = session?.id
    }
    ShelfDetail(close, blocksRail = false)
    Surface(Modifier.fillMaxSize().readingSurface().testTag("gameDetails").semantics { paneTitle = title },
        color = pageColor()) {
        Column {
            ArchiveBar(game.id, title, close, { editing = game.id }, { log(game) }, tools)
            HorizontalDivider()
            Column(Modifier.weight(1f).widthIn(max = 1024.dp).fillMaxWidth()
                .align(Alignment.Start).stitchVerticalScroll(rememberScrollState()).padding(pad),
                verticalArrangement = Arrangement.spacedBy(if (LocalShellCompact.current) 12.dp else 16.dp)) {
                ArchiveHeader(library, game, archive, titles, title, showGallery)
                ArchiveTabs(tab, archive.games.any { it.consoleMinutes != null }) { tabName = it.name }
                pages.SaveableStateProvider(tab.name) {
                    when (tab) {
                        ArchiveTab.Records -> {
                            GameArchivePlatforms(archive, game, { log(it) }, { editing = it.id },
                                { owner, session -> log(owner, session) }, { owner, session -> removal = owner to session },
                                { managing = true }, { manageId = it.id })
                            HorizontalDivider()
                            GameLinks(library, game, games, open)
                        }
                        ArchiveTab.Analytics -> GameArchiveAnalytics(archive)
                        ArchiveTab.Achievements -> GameArchiveAchievements(archive, titles)
                        ArchiveTab.Personal -> {
                            if (LocalShellCompact.current) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    StitchOutlinedButton({ editing = game.id }, Modifier.weight(1f).testTag("gameEdit"),
                                        shape = PanelShape) {
                                        StitchIcon(Glyph.Edit, Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(stringResource(Res.string.archive_edit))
                                    }
                                    tools()
                                    CompactDetailSearch()
                                }
                            }
                            GameArchivePersonal(library, game, showGallery)
                        }
                    }
                }
            }
        }
        ArchiveRemoval(management, removal) { removal = null }
    }
    tool?.let { selected ->
        when (selected) {
            ArchiveTool.Sources, ArchiveTool.Cover -> EntryMetadata(MediaKind.GAME, game.id, game.details.title,
                MetadataRequest(selected.label) { tool = null })
            ArchiveTool.Catalog -> GameCatalogPanel(library, game) { tool = null }
        }
    }
    if (gallery && screenshots != null) ScreenshotGallery(screenshots, sources.files, game.id, shot) {
        gallery = false
        shot = null
    }
    archive.games.find { it.id == manageId }?.let { target ->
        StitchAlertDialog(scrollBody = false, onDismissRequest = { manageId = null }, title = { Text(titles.primary(target)) },
            text = {
                Column(Modifier.stitchVerticalScroll(rememberScrollState())) {
                    GameLinks(library, target, games) { manageId = null; open(it) }
                }
            },
            confirmButton = { StitchTextButton({ manageId = null }) { Text(stringResource(Res.string.metadata_close)) } })
    }
    if (managing) ArchivePlatformDialog(library, game, games, archive, relations) { managing = false }
    archive.games.find { it.id == editing }?.let { target ->
        GameEditor(library, target) { editing = null }
    }
    archive.games.find { it.id == logging }?.let { owner ->
        val session = owner.sessions.find { it.id == sessionId }
        if (sessionId == null || session != null) {
            SessionEditor(library, owner, session, { logging = null }, archive.games)
        }
    }
}

@Composable
private fun ArchiveTools(catalog: Boolean, open: (ArchiveTool) -> Unit) {
    var visible by remember { mutableStateOf(false) }
    val more = stringResource(Res.string.film_more)
    Box {
        StitchIconButton({ visible = true }, Modifier.testTag("gameMore").semantics { contentDescription = more }) {
            StitchIcon(Glyph.More)
        }
        StitchMenu(visible, { visible = false }) {
            for (item in ArchiveTool.entries) {
                if (item == ArchiveTool.Catalog && !catalog) continue
                StitchMenuItem({ Text(stringResource(item.label)) }, {
                    visible = false
                    open(item)
                }, Modifier.testTag(item.tag), leadingIcon = { StitchIcon(item.icon) })
            }
        }
    }
}

@Composable
private fun ArchiveBar(
    gameId: String, title: String, close: () -> Unit, edit: () -> Unit, log: () -> Unit, tools: @Composable () -> Unit,
) {
    val compact = LocalShellCompact.current
    val focus = remember { FocusRequester() }
    val back = stringResource(Res.string.shelf_back)
    val editLabel = stringResource(Res.string.archive_edit)
    val action = stringResource(Res.string.record_play)
    Row(Modifier.fillMaxWidth().testTag("gameArchiveBar").heightIn(max = 112.dp).stitchVerticalScroll(rememberScrollState())
        .padding(start = if (compact) 4.dp else 10.dp, end = if (compact) 16.dp else 24.dp, top = if (compact) 4.dp else 8.dp, bottom = if (compact) 4.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (compact) 0.dp else 8.dp)) {
        StitchIconButton(close, Modifier.focusRequester(focus).testTag("entryBack").semantics { contentDescription = back }) {
            StitchIcon(Glyph.Back)
        }
        Text(title, Modifier.weight(1f).testTag("gameArchiveTitle").semantics { heading() }, maxLines = 1,
            overflow = TextOverflow.Ellipsis, style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge)
        if (!compact) {
            tools()
            ArchiveAction(editLabel, Glyph.Edit, "gameEdit", edit, primary = false)
        }
        ArchiveAction(action, Glyph.Plus, "gameLog", log, primary = true)
    }
    LaunchedEffect(gameId) { focus.requestFocus() }
}

@Composable
private fun ArchiveAction(label: String, icon: Glyph, tag: String, click: () -> Unit, primary: Boolean) {
    val compact = LocalShellCompact.current
    val colors = MaterialTheme.colorScheme
    // The clickable surface reserves the touch target outside the smaller visible button.
    Surface(onClick = click, modifier = Modifier.testTag(tag).semantics { role = Role.Button },
        shape = PanelShape, border = if (primary) null else BorderStroke(1.dp, colors.outlineVariant),
        color = if (primary) colors.primary else colors.surfaceContainerLowest,
        contentColor = if (primary) colors.onPrimary else colors.onSurface) {
        Row(Modifier.heightIn(min = 32.dp).padding(horizontal = if (compact) 10.dp else 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            StitchIcon(icon, Modifier.size(16.dp))
            Text(label, style = if (compact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun ArchiveTabs(current: ArchiveTab, console: Boolean, select: (ArchiveTab) -> Unit) {
    val tabs = ArchiveTab.entries.map {
        val activity = console && it == ArchiveTab.Achievements
        DetailTab(stringResource(if (activity) Res.string.client_playtime else it.label),
            if (activity) Glyph.Clock else it.icon, "gameTab" + it.name)
    }
    if (!LocalShellCompact.current) {
        DesktopDetailTabs(tabs, current.ordinal) { select(ArchiveTab.entries[it]) }
        return
    }
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxWidth()) {
        HorizontalDivider(Modifier.align(Alignment.BottomCenter))
        Row(Modifier.selectableGroup().fillMaxWidth().height(IntrinsicSize.Min)) {
            tabs.forEachIndexed { index, tab ->
                val selected = index == current.ordinal
                val interaction = remember { MutableInteractionSource() }
                val focused by interaction.collectIsFocusedAsState()
                val hovered by interaction.collectIsHoveredAsState()
                val pressed by interaction.collectIsPressedAsState()
                val ink = if (selected || focused || hovered) colors.onSurface else colors.onSurfaceVariant
                Box(Modifier.weight(if (tab.label.length > 10) 1.35f else 1f).fillMaxHeight()
                    .heightIn(min = 48.dp).testTag(tab.tag)
                    .then(if (pressed) Modifier.background(colors.surfaceContainerLow) else Modifier)
                    .then(if (focused) Modifier.background(colors.focusFill, MaterialTheme.shapes.small) else Modifier)
                    .selectable(selected, interaction, indication = null, role = Role.Tab) { select(ArchiveTab.entries[index]) },
                    contentAlignment = Alignment.Center) {
                    Text(tab.label, Modifier.padding(horizontal = 2.dp, vertical = 10.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        style = MaterialTheme.typography.labelMedium, color = ink)
                    if (selected) HorizontalDivider(Modifier.align(Alignment.BottomCenter), thickness = 2.dp, color = colors.primary)
                }
            }
        }
    }
}
