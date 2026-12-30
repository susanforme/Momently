package app.momently

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.text.font.FontWeight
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
}

@Composable
internal fun GameDetailPage(
    library: GameLibrary, management: LibraryManagement, game: Game, games: List<Game>,
    close: () -> Unit, open: (Game) -> Unit,
) {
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
    ShelfModal(close)
    Surface(Modifier.fillMaxSize().testTag("gameDetails").semantics { paneTitle = game.details.title },
        color = MaterialTheme.colorScheme.surfaceContainerLowest) {
        Column {
            ArchiveBar(game, close, { editing = game.id }, { log(game) }, showGallery)
            HorizontalDivider()
            Column(Modifier.weight(1f).widthIn(max = 1160.dp).fillMaxWidth()
                .align(Alignment.CenterHorizontally).verticalScroll(rememberScrollState()).padding(pad),
                verticalArrangement = Arrangement.spacedBy(18.dp)) {
                ArchiveHeader(library, game, archive)
                ArchiveTabs(tab) { tabName = it.name }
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
                        ArchiveTab.Personal -> GameArchivePersonal(library, game, showGallery)
                    }
                    if (tab != ArchiveTab.Analytics) {
                        HorizontalDivider()
                        if (tab == ArchiveTab.Personal) {
                            val facts = listOfNotNull(
                                game.details.genre.takeIf { it.isNotBlank() },
                                game.details.releaseDate?.let { stringResource(Res.string.game_release) + "  " + it },
                            )
                            if (facts.isNotEmpty()) Text(facts.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
                        }
                        GameCatalogPanel(library, game)
                        EntryMetadata(MediaKind.GAME, game.id, game.details.title)
                    }
                }
            }
        }
        ArchiveRemoval(management, removal) { removal = null }
    }
    if (gallery && screenshots != null) ScreenshotGallery(screenshots, sources.files, game.id, shot) {
        gallery = false
        shot = null
    }
    archive.games.find { it.id == manageId }?.let { target ->
        AlertDialog(onDismissRequest = { manageId = null }, title = { Text(target.details.title) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    GameLinks(library, target, games) { manageId = null; open(it) }
                }
            },
            confirmButton = { TextButton({ manageId = null }) { Text(stringResource(Res.string.metadata_close)) } })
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
private fun ArchiveBar(game: Game, close: () -> Unit, edit: () -> Unit, log: () -> Unit, gallery: ((Screenshot?) -> Unit)?) {
    val compact = LocalShellCompact.current
    val focus = remember { FocusRequester() }
    val back = stringResource(Res.string.shelf_back)
    val editLabel = stringResource(Res.string.archive_edit)
    val pictures = stringResource(Res.string.v2_shots_compact)
    val action = stringResource(Res.string.record_play)
    Row(Modifier.fillMaxWidth().heightIn(max = 112.dp).verticalScroll(rememberScrollState())
        .padding(horizontal = if (compact) 4.dp else 16.dp, vertical = if (compact) 4.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (compact) 0.dp else 8.dp)) {
        IconButton(close, Modifier.focusRequester(focus).testTag("entryBack").semantics { contentDescription = back }) {
            StitchIcon(Glyph.Back)
        }
        Text(game.details.title, Modifier.weight(1f).semantics { heading() }, maxLines = 2,
            overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleLarge)
        if (gallery != null) IconButton({ gallery(null) }, Modifier.testTag("gameGallery")) {
            StitchIcon(Glyph.Grid, Modifier.size(19.dp).semantics { contentDescription = pictures })
        }
        if (compact) IconButton(edit, Modifier.testTag("gameEdit")) {
            StitchIcon(Glyph.Edit, Modifier.size(18.dp).semantics { contentDescription = editLabel })
        } else OutlinedButton(edit, Modifier.testTag("gameEdit"), shape = PanelShape) {
            StitchIcon(Glyph.Edit, Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(editLabel)
        }
        Button(log, Modifier.testTag("gameLog").heightIn(min = if (compact) 44.dp else 36.dp), shape = PanelShape,
            contentPadding = PaddingValues(horizontal = if (compact) 9.dp else 14.dp, vertical = 8.dp)) {
            StitchIcon(Glyph.Plus, Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(action, style = MaterialTheme.typography.labelMedium)
        }
        CompactDetailSearch()
    }
    LaunchedEffect(game.id) { focus.requestFocus() }
}

@Composable
private fun ArchiveTabs(current: ArchiveTab, select: (ArchiveTab) -> Unit) {
    val compact = LocalShellCompact.current
    val colors = MaterialTheme.colorScheme
    Column {
        Row(Modifier.selectableGroup().fillMaxWidth()) {
            ArchiveTab.entries.forEach { tab ->
                val selected = current == tab
                Tab(selected, { select(tab) },
                    (if (compact) Modifier.weight(1f) else Modifier.width(156.dp))
                        .testTag("gameTab" + tab.name), selectedContentColor = colors.onSurface,
                    unselectedContentColor = colors.onSurfaceVariant) {
                    Row(Modifier.heightIn(min = 48.dp).padding(horizontal = if (compact) 2.dp else 16.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        if (!compact) {
                            StitchIcon(tab.icon, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(stringResource(tab.label), style = MaterialTheme.typography.titleSmall,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
                    }
                    Box(Modifier.fillMaxWidth().height(2.dp).background(if (selected) colors.primary else colors.surfaceContainerLowest))
                }
            }
        }
        HorizontalDivider()
    }
}
