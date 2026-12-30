package app.momently

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.momently.data.providers.GameCatalogClient
import app.momently.media.*
import app.momently.resources.*
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

internal val GameFact.label: StringResource get() = when (this) {
    GameFact.PLATFORM -> Res.string.game_platform
    GameFact.EDITION -> Res.string.game_edition
    GameFact.SCORE -> Res.string.archive_external_score
    GameFact.OVERVIEW -> Res.string.archive_intro
    GameFact.DEVELOPER -> Res.string.game_developer
    GameFact.PUBLISHER -> Res.string.game_publisher
    GameFact.GENRE -> Res.string.game_genre
    GameFact.RELEASE -> Res.string.game_release
}

private val GridRole.label: StringResource get() = when (this) {
    GridRole.COVER -> Res.string.metadata_cover
    GridRole.BACKDROP -> Res.string.art_backdrop
    GridRole.LOGO -> Res.string.art_logo
    GridRole.ICON -> Res.string.catalog_icon
}

@Composable
private fun PublicLink(label: String, url: String) {
    val browser = LocalUriHandler.current
    var failed by remember(url) { mutableStateOf(false) }
    StitchTextButton({ failed = runCatching { browser.openUri(url) }.isFailure }) { Text(label) }
    if (failed) Text(stringResource(Res.string.metadata_browse_failed), color = MaterialTheme.colorScheme.error)
}

@Composable
internal fun GameCatalogPanel(library: GameLibrary, game: Game) {
    val store = library.catalog ?: return
    key(store, game.id) {
        var opened by remember { mutableStateOf(false) }
        StitchOutlinedButton({ opened = true }, Modifier.testTag("gameCatalogOpen")) {
            Text(stringResource(Res.string.catalog_title))
        }
        RecordFeed(remember { store.origins(game.id) }) { origins ->
            val active = origins.filter { it.appliesTo(game.details) }
            active.groupBy { it.identity to it.savedAtMillis }.forEach { (key, facts) ->
                val (source, at) = key
                val date = Instant.fromEpochMilliseconds(at).toLocalDateTime(TimeZone.currentSystemDefault()).date
                val fields = facts.map { stringResource(it.field.label) }.joinToString(" · ")
                PublicLink("${source.credit} · ${facts.first().originalTitle} · $date · $fields", source.page)
            }
            if (opened) {
                val links = LocalSources.current.store
                RecordFeed(remember(links) { links.links(MediaRef(MediaKind.GAME, game.id)) }) { pages ->
                    CatalogDialog(store, game, active, pages) { opened = false }
                }
            }
        }
    }
}

@Composable
private fun CatalogDialog(
    store: GameCatalogStore, game: Game, origins: List<GameFactOrigin>, pages: List<MetadataCandidate>,
    dismiss: () -> Unit,
) {
    val linked = pages.firstOrNull { it.provider == ProviderId.STEAM } ?: pages.firstOrNull { it.provider == ProviderId.IGDB }
    var source by remember(linked) { mutableStateOf(if (linked == null) GameCatalog.RAWG else GameCatalog.WIKI) }
    var saving by remember { mutableStateOf(false) }
    fun close() { if (!saving) dismiss() }
    EditorSurface(::close, Modifier.widthIn(max = 520.dp).imePadding()) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(Gutter),
            verticalArrangement = Arrangement.spacedBy(Gap)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(Res.string.catalog_title), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                StitchTextButton(::close, enabled = !saving) { Text(stringResource(Res.string.cancel_label)) }
            }
            Text(listOf(game.details.title, game.details.platform, game.details.edition)
                .filter(String::isNotBlank).joinToString(" · "), style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GameCatalog.entries.filter { linked != null || it != GameCatalog.WIKI }.forEach {
                    StitchChoice(source == it, { source = it }, { Text(it.label) }, Modifier.testTag("catalog-" + it.name),
                        enabled = !saving)
                }
            }
            val page = when (source) {
                GameCatalog.WIKI -> linked
                GameCatalog.MOBY -> linked?.takeIf { it.provider == ProviderId.STEAM }
                GameCatalog.GRID -> pages.firstOrNull { it.provider == ProviderId.STEAMGRIDDB }
                    ?: pages.firstOrNull { it.provider == ProviderId.STEAM }
                GameCatalog.IGDB -> pages.firstOrNull { it.provider == ProviderId.IGDB }
                else -> null
            }
            val prior = origins.firstOrNull { it.identity.source == source }?.identity
            key(source, prior, page, game.details) {
                CatalogSearch(source, game, prior, page, origins) { selected, fields ->
                    saving = true
                    try {
                        store.fill(game, selected, fields)
                        dismiss()
                    } finally { saving = false }
                }
            }
            FlowRow {
                PublicLink("PCGamingWiki", "https://www.pcgamingwiki.com/")
                PublicLink("Giant Bomb", "https://www.giantbomb.com/wiki/")
            }
        }
    }
}

@Composable
private fun CatalogSearch(
    source: GameCatalog, game: Game, prior: CatalogIdentity?, page: MetadataCandidate?, origins: List<GameFactOrigin>,
    save: suspend (CatalogGame, Set<GameFact>) -> Unit,
) {
    var local by remember { mutableStateOf(source == GameCatalog.MOBY) }
    val needsKey = !local && source != GameCatalog.WIKI
    val language = preferredMetadataLanguage()
    val service = remember { GameCatalogClient() }
    val scope = rememberCoroutineScope()
    val secret = remember { TextFieldState() }
    DisposableEffect(Unit) { onDispose { secret.clearText(); service.close() } }
    var clientId by remember { mutableStateOf("") }
    var term by remember { mutableStateOf(if (local) "" else game.details.title) }
    var matches by remember { mutableStateOf<List<CatalogGame>?>(null) }
    var selected by remember { mutableStateOf<CatalogGame?>(null) }
    var chosen by remember { mutableStateOf(emptySet<GameFact>()) }
    var role by remember { mutableStateOf(GridRole.COVER) }
    var images by remember { mutableStateOf<List<GridImage>?>(null) }
    var preview by remember { mutableStateOf<Pair<String, ImageBitmap>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<StringResource?>(null) }

    fun clear() {
        matches = null
        selected = null
        images = null
        preview = null
        message = null
    }
    fun run(failure: StringResource, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = null
        scope.launch {
            try { action() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: ProviderAccessException) { message = Res.string.catalog_denied }
            catch (_: ProviderBusyException) { message = Res.string.metadata_busy }
            catch (_: Exception) { message = failure }
            finally { busy = false }
        }
    }
    suspend fun select(candidate: CatalogGame) {
        selected = null
        preview = null
        images = null
        val item = when {
            source == GameCatalog.WIKI -> service.wikiDetails(candidate, language)
            source == GameCatalog.RAWG && prior == null -> service.details(candidate.identity, secret.text.toString().trim())
            else -> candidate
        }
        if (source == GameCatalog.GRID) images = service.images(item.identity, role, secret.text.toString().trim())
        selected = item
        chosen = item.missingIn(game.details, origins).keys
    }
    Text(stringResource(when (source) {
        GameCatalog.WIKI -> Res.string.catalog_wiki_help
        GameCatalog.IGDB -> Res.string.catalog_igdb_help
        GameCatalog.MOBY -> if (local) Res.string.catalog_moby_help else Res.string.catalog_moby_api
        GameCatalog.GRID -> Res.string.catalog_grid_help
        GameCatalog.RAWG -> Res.string.catalog_rawg_help
    }), style = MaterialTheme.typography.bodySmall)
    PublicLink(source.label + " · " + stringResource(Res.string.catalog_terms), source.docs)
    if (source == GameCatalog.MOBY) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        fun switchMode(offline: Boolean) {
            local = offline
            term = if (offline) "" else game.details.title
            secret.clearText()
            clear()
        }
        StitchChoice(local, { switchMode(true) }, { Text("JSON") }, enabled = !busy)
        StitchChoice(!local, { switchMode(false) }, { Text("API v2") }, enabled = !busy)
    }
    if (needsKey) {
        if (source == GameCatalog.IGDB) StitchTextField(
            clientId, { clientId = it.trim(); clear() }, Modifier.fillMaxWidth(), enabled = !busy,
            label = { Text("Client-ID") }, singleLine = true,
        )
        val label = stringResource(Res.string.catalog_key)
        Text(label, style = MaterialTheme.typography.labelLarge)
        BasicSecureTextField(secret, Modifier.fillMaxWidth().testTag("gameCatalogKey")
            .semantics { contentDescription = label }
            .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.small).padding(16.dp),
            enabled = !busy, textObfuscationMode = TextObfuscationMode.Hidden,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface))
        LaunchedEffect(secret.text) { clear() }
    }
    if (local || (page == null && prior == null)) {
        StitchTextField(term, { term = it.take(if (local) 500_000 else 256); clear() },
            Modifier.fillMaxWidth().testTag("gameCatalogTerm"), singleLine = !local, enabled = !busy,
            maxLines = if (local) 5 else 1,
            label = { Text(stringResource(if (local) Res.string.catalog_json else Res.string.game_title)) })
    } else {
        Text(stringResource(Res.string.catalog_exact, prior?.id ?: page!!.externalId))
    }
    if (source == GameCatalog.GRID) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GridRole.entries.forEach { option ->
            StitchChoice(role == option, {
                role = option
                selected?.let { run(Res.string.metadata_search_failed) { select(it) } }
            }, { Text(stringResource(option.label)) }, enabled = !busy)
        }
    }
    StitchButton({
        clear()
        run(if (local) Res.string.game_catalog_invalid else Res.string.metadata_search_failed) {
            val results = service.search(source, term, secret.text.toString().trim(), clientId, prior, page, language)
                .sortedByDescending { it.relevanceTo(game.details) }
            matches = results
            if (results.size == 1) select(results.single())
        }
    }, Modifier.testTag("gameCatalogSearch"), enabled = !busy && term.isNotBlank() &&
        (!needsKey || secret.text.isNotBlank()) && (source != GameCatalog.IGDB || clientId.isNotBlank())) {
        Text(stringResource(if (local) Res.string.catalog_read else Res.string.metadata_search))
    }
    if (busy) BusyBar(Modifier.fillMaxWidth())
    val notice = message ?: if (matches?.isEmpty() == true || images?.isEmpty() == true) Res.string.metadata_none else null
    if (notice != null) Text(stringResource(notice), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = if (message != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
    matches.orEmpty().forEach { item ->
        val title = listOf(item.title, item.original.takeIf { it != item.title }, item.edition, item.released?.toString(),
            item.platforms.joinToString(" / ")).filterNotNull().filter(String::isNotEmpty).joinToString(" · ")
        Row(verticalAlignment = Alignment.CenterVertically) {
            StitchChoice(selected?.identity == item.identity, {
                run(Res.string.metadata_search_failed) { select(item) }
            }, { Text(title) }, Modifier.weight(1f), enabled = !busy)
            PublicLink("${item.identity.credit} #${item.identity.id}", item.identity.page)
        }
    }
    val item = selected ?: return
    if (source == GameCatalog.GRID) {
        val decoder = remember { CoverDecoder() }
        val remote = LocalSources.current.service
        images.orEmpty().forEach { image ->
            val credit = listOfNotNull(image.author.ifBlank { null },
                image.width?.let { width -> image.height?.let { "$width × $it" } }, "#${image.id}").joinToString(" · ")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { PublicLink(credit, image.sourcePage) }
                if (image.url.endsWith(".jpg") || image.url.endsWith(".png")) {
                    StitchTextButton({
                        preview = null
                        run(Res.string.metadata_download_failed) {
                            preview = image.id to decoder.decode(remote.download(ArtworkSource.URL, image.url))
                        }
                    }, enabled = !busy) { Text(stringResource(Res.string.catalog_preview)) }
                }
            }
            preview?.takeIf { it.first == image.id }?.let { Image(it.second, credit, Modifier.fillMaxWidth().heightIn(max = 256.dp)) }
        }
        return
    }
    if (item.original.isNotBlank() && item.original != item.title) Text(item.original)
    if (source == GameCatalog.WIKI && item.platforms.size > 1) Text(item.platforms.joinToString(" / "))
    val changes = item.missingIn(game.details, origins)
    Text(stringResource(if (changes.isEmpty()) Res.string.catalog_complete else Res.string.catalog_missing))
    changes.forEach { (field, value) ->
        Row(Modifier.fillMaxWidth().toggleable(field in chosen, enabled = !busy, role = Role.Checkbox) {
            chosen = if (it) chosen + field else chosen - field
        }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            StitchCheckbox(field in chosen, onCheckedChange = null, enabled = !busy)
            Text(stringResource(field.label) + " · " + value)
        }
    }
    if (changes.isNotEmpty()) StitchButton({
        run(Res.string.catalog_save_failed) { save(item, chosen) }
    }, Modifier.testTag("gameCatalogConfirm"), enabled = !busy && chosen.isNotEmpty()) {
        Text(stringResource(Res.string.catalog_apply))
    }
}

@Composable
internal fun StoreBrowseLinks(query: String) {
    if (query.isBlank()) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PublicLink("Steam ↗", app.momently.data.providers.storeBrowseUrl(GameStore.STEAM, query))
        PublicLink("Epic Games ↗", app.momently.data.providers.storeBrowseUrl(GameStore.EPIC, query))
    }
}
