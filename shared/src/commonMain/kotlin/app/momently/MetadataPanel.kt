package app.momently

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private data class Extras(val links: List<MetadataCandidate>, val cover: Artwork?, val failed: Boolean = false)
private data class RoleImage(val image: Artwork?, val failed: Boolean = false)

internal val ArtworkRole.labelResource: StringResource
    get() = when (this) {
        ArtworkRole.COVER -> Res.string.metadata_cover
        ArtworkRole.BACKDROP -> Res.string.art_backdrop
        ArtworkRole.LOGO -> Res.string.art_logo
        ArtworkRole.SCREENSHOT -> Res.string.art_screenshot
        ArtworkRole.ARTIST -> Res.string.art_artist
    }

private val Artwork.availability: StringResource
    get() = when {
        bytes != null -> Res.string.metadata_offline
        source == ArtworkSource.FILE -> Res.string.art_original_missing
        source == ArtworkSource.SERVER -> Res.string.art_server_missing
        else -> Res.string.metadata_missing
    }

@Composable
internal fun MetadataPanel(
    ref: MediaRef,
    title: String,
    store: EnrichmentStore,
    service: MetadataService,
    saveImage: (suspend (ByteArray) -> Boolean)? = null,
    chooseImage: suspend () -> Artwork?,
) {
    key(ref, store) { PanelBody(ref, title, store, service, saveImage, chooseImage) }
}

@Composable
private fun PanelBody(
    ref: MediaRef,
    title: String,
    store: EnrichmentStore,
    service: MetadataService,
    saveImage: (suspend (ByteArray) -> Boolean)?,
    chooseImage: suspend () -> Artwork?,
) {
    var reload by remember { mutableIntStateOf(0) }
    val state = remember(reload) {
        combine(store.links(ref), store.artwork(ref)) { links, cover -> Extras(links, cover) }
            .catch { emit(Extras(emptyList(), null, failed = true)) }
    }.collectAsState(null).value ?: return
    if (state.failed) {
        TextButton({ reload++ }) { Text(stringResource(Res.string.metadata_load_error)) }
        return
    }
    var dialog by remember { mutableStateOf<StringResource?>(null) }
    val cover = state.cover
    if (ref.kind == MediaKind.MOVIE) {
        MovieDetailRow(stringResource(Res.string.film_sources), stringResource(Res.string.film_source_count, state.links.size),
            "metadataOpen") { dialog = Res.string.metadata_sources }
        val status = cover?.let { stringResource(it.availability) }.orEmpty()
        MovieDetailRow(stringResource(Res.string.metadata_cover), status, "artworkOpen") { dialog = Res.string.metadata_cover }
    } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Gap)) {
        if (cover?.bytes != null) {
            CoverImage(cover, title, Modifier.size(68.dp, 92.dp).testTag("artworkThumbnail"))
        }
        Column {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                OutlinedButton({ dialog = Res.string.metadata_sources }, Modifier.testTag("metadataOpen")) {
                    Text(stringResource(Res.string.metadata_count, state.links.size))
                }
                OutlinedButton({ dialog = Res.string.metadata_cover }, Modifier.testTag("artworkOpen")) {
                    Text(stringResource(Res.string.metadata_cover))
                }
            }
            if (cover != null) {
                Text(artworkLabel(cover) + " · " + stringResource(cover.availability),
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    val page = dialog ?: return
    SourceDialog(page, title, { dialog = null }) { actions ->
        if (page == Res.string.metadata_sources) {
            Sources(ref, title, state, store, service, actions)
        } else {
            var role by remember { mutableStateOf(ArtworkRole.COVER) }
            val roles = when (ref.kind) {
                MediaKind.GAME -> listOf(ArtworkRole.COVER, ArtworkRole.BACKDROP, ArtworkRole.LOGO, ArtworkRole.SCREENSHOT)
                MediaKind.MUSIC -> listOf(ArtworkRole.COVER, ArtworkRole.ARTIST, ArtworkRole.BACKDROP)
                else -> listOf(ArtworkRole.COVER, ArtworkRole.BACKDROP, ArtworkRole.LOGO)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                for (item in roles) {
                    FilterChip(item == role, { role = item }, { Text(stringResource(item.labelResource)) },
                        Modifier.testTag("artRole-$item"), enabled = !actions.busy)
                }
            }
            key(role) {
                if (role == ArtworkRole.COVER) {
                    val linked = state.links.firstOrNull { it.provider.coverSource != null }
                    Covers(ref, title, role, cover, linked, store, service, saveImage, chooseImage, actions)
                } else {
                    // An unknown image must never count as an empty slot when replacing artwork.
                    var attempt by remember { mutableIntStateOf(0) }
                    key(attempt) {
                        val extra = remember {
                            store.artwork(ref, role).map { RoleImage(it) }.catch { emit(RoleImage(null, failed = true)) }
                        }.collectAsState(null).value
                        when {
                            extra == null -> BusyBar(Modifier.fillMaxWidth().testTag("artRoleLoading"))
                            extra.failed -> {
                                LaunchedEffect(Unit) { actions.confirmation = null }
                                TextButton({ attempt++ }, Modifier.testTag("artRoleRetry")) {
                                    Text(stringResource(Res.string.metadata_load_error))
                                }
                            }
                            else -> Covers(ref, title, role, extra.image, null, store, service, saveImage, chooseImage, actions)
                        }
                    }
                }
            }
        }
    }
}

private class Confirmation(
    val question: String,
    val label: StringResource,
    val execute: suspend () -> Unit,
    val failure: StringResource,
) {
    constructor(question: String, label: StringResource, action: suspend () -> Unit) :
        this(question, label, action, Res.string.metadata_link_error)
}

private class Actions(private val scope: CoroutineScope, val close: () -> Unit) {
    val scroll = ScrollState(0)
    var confirmation by mutableStateOf<Confirmation?>(null)
    var busy by mutableStateOf(false)
    var error by mutableStateOf<StringResource?>(null)
    var notice by mutableStateOf<StringResource?>(null)

    fun run(failure: StringResource = Res.string.metadata_link_error, task: suspend () -> Unit) {
        if (busy) return
        error = null
        notice = null
        busy = true
        scope.launch {
            try {
                task()
                confirmation = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: ImageCacheDenied) {
                error = Res.string.metadata_cache_denied
            } catch (_: ProviderAccessException) {
                error = Res.string.metadata_token_error
            } catch (_: ProviderBusyException) {
                error = Res.string.metadata_busy
            } catch (_: Exception) {
                error = failure
            } finally {
                busy = false
            }
        }
    }
}

@Composable
private fun SourceDialog(
    page: StringResource,
    title: String,
    close: () -> Unit,
    content: @Composable (Actions) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val actions = remember { Actions(scope, close) }
    val confirmation = actions.confirmation
    val idle = !actions.busy
    fun back() {
        if (!idle) return
        if (confirmation == null) close() else {
            actions.error = null
            actions.confirmation = null
        }
    }
    Dialog(onDismissRequest = ::back) {
        Surface(Modifier.widthIn(max = 520.dp).imePadding(), shape = PanelShape) {
            Column(Modifier.fillMaxWidth().padding(Gutter), verticalArrangement = Arrangement.spacedBy(Gap)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(page), Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.titleLarge)
                    TextButton(::back, Modifier.testTag("metadataClose"), enabled = idle) {
                        Text(stringResource(if (confirmation == null) Res.string.metadata_close else Res.string.cancel_label))
                    }
                }
                if (!idle) BusyBar(Modifier.fillMaxWidth())
                (actions.error ?: actions.notice)?.let {
                    Text(stringResource(it), Modifier.testTag("metadataNotice").semantics { liveRegion = LiveRegionMode.Polite },
                        color = if (actions.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                }
                Column(Modifier.weight(1f, fill = false).verticalScroll(actions.scroll),
                    verticalArrangement = Arrangement.spacedBy(Gap)) {
                    if (title.isNotBlank()) Text(title, style = MaterialTheme.typography.titleMedium)
                    content(actions)
                }
            }
        }
    }
    // Keep the underlying preview mounted while confirming so cancel preserves input and bytes.
    if (confirmation != null) {
        AlertDialog(
            onDismissRequest = ::back,
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(confirmation.question, Modifier.testTag("metadataQuestion"))
                    if (!idle) BusyBar(Modifier.fillMaxWidth())
                    actions.error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                Button({ actions.run(confirmation.failure, confirmation.execute) }, Modifier.testTag("metadataConfirm"), enabled = idle) {
                    Text(stringResource(confirmation.label))
                }
            },
            dismissButton = {
                TextButton(::back, Modifier.testTag("metadataCancel"), enabled = idle) {
                    Text(stringResource(Res.string.cancel_label))
                }
            },
        )
    }
}

internal val ProviderId.label get() = when (this) {
    ProviderId.TMDB -> "TMDB"
    ProviderId.WIKIDATA -> "Wikidata"
    ProviderId.TVMAZE -> "TVmaze"
    ProviderId.MUSICBRAINZ -> "MusicBrainz"
    ProviderId.FREETOGAME -> "FreeToGame"
    else -> requireNotNull(GamePage.forProvider(this)).label
}

private val ProviderId.coverSource get() = when (this) {
    ProviderId.TMDB -> ArtworkSource.TMDB
    ProviderId.TVMAZE -> ArtworkSource.TVMAZE
    ProviderId.FREETOGAME -> ArtworkSource.FREETOGAME
    ProviderId.MUSICBRAINZ -> ArtworkSource.COVER_ART_ARCHIVE
    ProviderId.WIKIDATA, ProviderId.STEAM, ProviderId.IGDB, ProviderId.STEAMGRIDDB -> null
}

@Composable
private fun Sources(
    ref: MediaRef,
    title: String,
    state: Extras,
    store: EnrichmentStore,
    service: MetadataService,
    actions: Actions,
) {
    val preferred = preferredMetadataLanguage()
    val links = state.links.sortedBy { it.language.substringBefore('-') != preferred }
    val coverRemoval = " " + stringResource(Res.string.metadata_linked_cover_removal)
    val idle = !actions.busy
    if (links.isNotEmpty()) {
        Text(stringResource(Res.string.metadata_linked), style = MaterialTheme.typography.titleSmall)
        val variants = links.groupingBy { it.provider }.eachCount()
        for (link in links) {
            Candidate(link, actions) {
                val prompt = stringResource(Res.string.metadata_unlink_prompt, link.title) +
                    (if (variants.getValue(link.provider) > 1) stringResource(Res.string.metadata_all_languages) else "") +
                    if (state.cover != null && link.provider.coverSource == state.cover.source) coverRemoval else ""
                val unlink = stringResource(Res.string.metadata_unlink)
                TextButton({
                    actions.confirmation = Confirmation(prompt, Res.string.metadata_unlink) {
                        store.unlink(ref, link.provider)
                    }
                }, Modifier.testTag("metadataUnlink-" + link.externalId).forCandidate(unlink, link), enabled = idle) {
                    Text(unlink)
                }
            }
        }
        HorizontalDivider()
    }
    val gameWiki = links.firstOrNull { it.provider == ProviderId.WIKIDATA && ref.kind == MediaKind.GAME }
    if (ref.kind == MediaKind.GAME && gameWiki == null) {
        val pages = links.filter { it.provider == ProviderId.STEAM || it.provider == ProviderId.IGDB }
        if (pages.isNotEmpty()) {
            WikiGameLookup(ref, title, pages, preferred, service, store, actions)
            HorizontalDivider()
        }
    }
    if (gameWiki != null) {
        var choices by remember(ref, gameWiki.externalId, preferred) { mutableStateOf<List<MetadataCandidate>?>(null) }
        OutlinedButton({
            choices = null
            actions.run(Res.string.metadata_search_failed) {
                choices = service.wikiFacts(ref.kind, gameWiki.externalId, preferred).gamePages
            }
        }, Modifier.testTag("wikiGamePages"), enabled = idle) {
            Text(stringResource(Res.string.game_page_discover))
        }
        choices?.let { candidates ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(if (candidates.isEmpty()) Res.string.metadata_none else Res.string.game_page_check),
                    Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite })
                TextButton({ choices = null }, Modifier.testTag("wikiHidePages"), enabled = idle) {
                    Text(stringResource(Res.string.game_page_hide))
                }
            }
            candidates.forEach { candidate ->
                Candidate(candidate, actions) {
                    val previous = links.firstOrNull { it.provider == candidate.provider }
                    val confirm = stringResource(Res.string.game_page_confirm, candidate.title, gameWiki.externalId)
                    val warning = if (previous == null) "" else "\n" + stringResource(
                        Res.string.metadata_replace_prompt, previous.title, candidate.title,
                    )
                    val label = if (previous == null) Res.string.metadata_link else Res.string.metadata_replace
                    val action = stringResource(label)
                    TextButton({
                        actions.confirmation = Confirmation(confirm + warning, label) {
                            store.linkGamePage(ref, gameWiki.externalId, previous, candidate)
                            choices = null
                            actions.scroll.scrollTo(0)
                        }
                    }, Modifier.testTag("wikiPage-" + candidate.externalId).forCandidate(action, candidate),
                        enabled = idle && previous != candidate) {
                        Text(action)
                    }
                }
            }
        }
        HorizontalDivider()
    }
    SearchSources(ref.kind, title, service, actions) { match, clear ->
        val existing = links.filter { it.provider == match.provider }
        val previous = existing.firstOrNull {
            it.externalId != match.externalId || it.provider != ProviderId.WIKIDATA || it.language.equals(match.language, ignoreCase = true)
        }
        val changesCover = state.cover != null && match.provider.coverSource == state.cover.source &&
            (previous == null || previous.externalId != match.externalId || previous.imageUrl != match.imageUrl)
        val prompt = stringResource(Res.string.metadata_replace_prompt, previous?.title.orEmpty(), match.title) +
            (if (existing.size > 1 && previous?.externalId != match.externalId) stringResource(Res.string.metadata_all_languages) else "") +
            if (changesCover) coverRemoval else ""
        val link: suspend () -> Unit = {
            store.link(ref, match)
            clear()
            actions.scroll.scrollTo(0)
        }
        val action = stringResource(if (previous == null) Res.string.metadata_link else Res.string.metadata_replace)
        OutlinedButton({
            if (previous == null) actions.run(task = link)
            else actions.confirmation = Confirmation(prompt, Res.string.metadata_replace, link)
        }, Modifier.testTag("metadataLink-" + match.externalId).forCandidate(action, match), enabled = idle && previous != match) {
            Text(action)
        }
    }
}

@Composable
private fun WikiGameLookup(
    ref: MediaRef, title: String, pages: List<MetadataCandidate>, language: String,
    service: MetadataService, store: EnrichmentStore, actions: Actions,
) {
    var preview by remember(ref, pages, language) {
        mutableStateOf<Pair<MetadataCandidate, List<MetadataCandidate>>?>(null)
    }
    Text(stringResource(Res.string.wiki_game_hint), style = MaterialTheme.typography.bodySmall)
    for (page in pages) {
        OutlinedButton({
            preview = null
            actions.run(Res.string.wiki_game_failed) {
                preview = page to service.wikiGames(page, language)
            }
        }, Modifier.testTag("wikiFind-" + page.provider.name), enabled = !actions.busy) {
            Text(stringResource(Res.string.wiki_game_find, page.title))
        }
    }
    val (page, matches) = preview ?: return
    val message = if (matches.isEmpty()) stringResource(Res.string.wiki_game_none, page.title)
        else stringResource(Res.string.wiki_game_matches, page.title, matches.size)
    Text(message, Modifier.testTag("wikiMatches").semantics { liveRegion = LiveRegionMode.Polite })
    TextButton({ preview = null }, Modifier.testTag("wikiHideMatches"), enabled = !actions.busy) {
        Text(stringResource(Res.string.game_page_hide))
    }
    for (match in matches) {
        Candidate(match, actions) {
            val question = stringResource(Res.string.wiki_game_confirm, title, match.title, match.externalId, page.title)
            val link = stringResource(Res.string.metadata_link)
            TextButton({
                actions.confirmation = Confirmation(question, Res.string.metadata_link) {
                    store.linkWikiGame(ref, page, match)
                    preview = null
                    actions.scroll.scrollTo(0)
                }
            }, Modifier.testTag("wikiMatch-" + match.externalId).forCandidate(link, match), enabled = !actions.busy) {
                Text(link)
            }
        }
    }
}

@Composable
internal fun MovieLookup(
    title: String, service: MetadataService, dismiss: () -> Unit, pick: (MetadataCandidate) -> Unit,
) {
    SourceDialog(Res.string.metadata_movie_lookup, title, dismiss) { actions ->
        SearchSources(MediaKind.MOVIE, title, service, actions) { match, _ ->
            val action = stringResource(if (title.isBlank()) Res.string.metadata_use_title else Res.string.lookup_pick)
            OutlinedButton({ pick(match) }, Modifier.testTag("pickMovie-" + match.externalId).forCandidate(action, match),
                enabled = !actions.busy) {
                Text(action)
            }
        }
    }
}

@Composable
internal fun DraftLookup(
    kind: MediaKind, title: String, service: MetadataService, dismiss: () -> Unit, pick: (MetadataCandidate) -> Unit,
) {
    SourceDialog(Res.string.lookup_open, title, dismiss) { actions ->
        Text(stringResource(Res.string.lookup_hint), style = MaterialTheme.typography.bodySmall)
        SearchSources(kind, title, service, actions, allowTmdb = false) { match, _ ->
            val fillsTitle = title.isBlank() && GamePage.forProvider(match.provider) == null
            val action = stringResource(if (fillsTitle) Res.string.lookup_fill else Res.string.lookup_pick)
            OutlinedButton({ pick(match) }, Modifier.testTag("pickSource-" + match.externalId).forCandidate(action, match),
                enabled = !actions.busy) {
                Text(action)
            }
        }
    }
}

@Composable
private fun SearchSources(
    kind: MediaKind, title: String, service: MetadataService, actions: Actions,
    allowTmdb: Boolean = true,
    onCandidate: @Composable (MetadataCandidate, () -> Unit) -> Unit,
) {
    var tmdb by remember { mutableStateOf(false) }
    val providers = when (kind) {
        MediaKind.SERIES -> listOf(ProviderId.TVMAZE, ProviderId.WIKIDATA)
        MediaKind.MUSIC -> listOf(ProviderId.MUSICBRAINZ, ProviderId.WIKIDATA)
        MediaKind.GAME -> listOf(ProviderId.FREETOGAME, ProviderId.WIKIDATA) + GamePage.entries.map { it.provider }
        else -> listOf(ProviderId.WIKIDATA)
    }
    val defaultProvider = LocalAppearance.current?.data?.get(kind)
    var provider by remember(defaultProvider) { mutableStateOf(defaultProvider ?: providers.first()) }
    // A per-search override never changes the saved default or a linked snapshot.
    val preferred = preferredMetadataLanguage()
    var language by remember(preferred) { mutableStateOf(preferred) }
    var query by remember { mutableStateOf(title.take(256)) }
    var results by remember(tmdb, provider, query, language) { mutableStateOf<List<MetadataCandidate>?>(null) }
    val idle = !actions.busy

    FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
        providers.forEach {
            FilterChip(!tmdb && provider == it, { tmdb = false; provider = it }, { Text(it.label) },
                Modifier.testTag("metadataProvider-" + it.name), enabled = idle)
        }
        if (allowTmdb && (kind == MediaKind.MOVIE || kind == MediaKind.SERIES)) {
            FilterChip(tmdb, { tmdb = true }, { Text("TMDB") }, Modifier.testTag("metadataTMDB"), enabled = idle)
        }
    }
    val page = GamePage.forProvider(provider)
    if (page != null) {
        var input by remember(page) { mutableStateOf("") }
        val candidate = remember(page, input) { page.resolve(input) }
        Text(stringResource(Res.string.game_page_hint), style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(
            input, { input = it }, Modifier.fillMaxWidth().testTag("gamePageReference"),
            label = { Text(stringResource(if (page == GamePage.Igdb) Res.string.game_page_slug else Res.string.game_page_id)) },
            singleLine = true, enabled = idle, isError = input.isNotBlank() && candidate == null,
            supportingText = {
                if (input.isNotBlank()) Text(candidate?.sourceUrl ?: stringResource(Res.string.game_page_invalid, page.label))
            },
        )
        if (candidate != null) Candidate(candidate, actions) { onCandidate(candidate) { input = "" } }
        return
    }
    if (tmdb || provider == ProviderId.WIKIDATA) {
        if (!tmdb) Text(stringResource(Res.string.metadata_unfiltered), style = MaterialTheme.typography.bodySmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap), verticalArrangement = Arrangement.Center) {
            Text(stringResource(Res.string.metadata_language), Modifier.align(Alignment.CenterVertically))
            FilterChip(language == "en", { language = "en" }, { Text(stringResource(Res.string.metadata_english)) },
                Modifier.testTag("metadataLanguage-en"), enabled = idle)
            FilterChip(language == "zh", { language = "zh" }, { Text(stringResource(Res.string.metadata_chinese)) },
                Modifier.testTag("metadataLanguage-zh"), enabled = idle)
        }
    }
    OutlinedTextField(query, { query = it.take(256) }, Modifier.fillMaxWidth().testTag("metadataQuery"),
        singleLine = true, enabled = idle, label = { Text(stringResource(Res.string.metadata_query)) })
    if (tmdb) {
        TmdbSearch(kind, query.trim(), language, service, actions)
        return
    }
    if (provider == ProviderId.FREETOGAME) {
        Text(stringResource(Res.string.metadata_games_info), style = MaterialTheme.typography.bodySmall)
        SourceLink("FreeToGame", "https://www.freetogame.com/", actions)
    } else Text(stringResource(Res.string.metadata_send, provider.label), style = MaterialTheme.typography.bodySmall)
    Button({
        results = null
        actions.run(Res.string.metadata_search_failed) {
            results = service.search(provider, kind, query.trim(), language)
        }
    }, Modifier.testTag("metadataSearch"), enabled = idle && query.isNotBlank()) {
        Text(stringResource(Res.string.metadata_search))
    }
    val matches = results ?: return
    Text(stringResource(if (matches.isEmpty()) Res.string.metadata_none else Res.string.metadata_preview),
        Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.titleSmall)
    for (match in matches) {
        Candidate(match, actions) { onCandidate(match) { results = null } }
    }
}

@Composable
private fun TmdbSearch(kind: MediaKind, query: String, language: String, service: MetadataService, actions: Actions) {
    // Never save credentials or licensed previews into restored state, the database or backups.
    val token = remember { TextFieldState() }
    val label = stringResource(Res.string.metadata_token)
    val idle = !actions.busy
    var results by remember(query, language) { mutableStateOf<List<ScreenPreview>?>(null) }
    Text(stringResource(Res.string.metadata_tmdb_info), style = MaterialTheme.typography.bodySmall)
    Text(label, style = MaterialTheme.typography.labelLarge)
    BasicSecureTextField(
        state = token,
        textObfuscationMode = TextObfuscationMode.Hidden,
        modifier = Modifier.fillMaxWidth().testTag("tmdbToken").semantics { contentDescription = label }
            .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.small).padding(16.dp),
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
        enabled = idle,
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
        Button({
            results = null
            actions.run(Res.string.metadata_search_failed) {
                results = service.previewTmdb(kind, query, language, token.text.toString().trim())
            }
        }, Modifier.testTag("metadataSearch"), enabled = idle && query.isNotBlank() && token.text.isNotBlank()) {
            Text(stringResource(Res.string.metadata_search))
        }
        TextButton({ token.clearText(); results = null }, enabled = idle) {
            Text(stringResource(Res.string.metadata_clear_token))
        }
    }
    Text(stringResource(Res.string.metadata_tmdb_credits), style = MaterialTheme.typography.titleSmall)
    TmdbLogo()
    Text("This product uses TMDB and the TMDB APIs but is not endorsed, certified, or otherwise approved by TMDB.",
        style = MaterialTheme.typography.bodySmall)
    SourceLink("TMDB", "https://www.themoviedb.org/api-terms-of-use", actions)
    val matches = results ?: return
    if (matches.isEmpty()) Text(stringResource(Res.string.metadata_none))
    for (match in matches) {
        HorizontalDivider()
        Text(listOf(match.title, match.date).filter(String::isNotBlank).joinToString(" · "),
            style = MaterialTheme.typography.titleMedium)
        if (match.overview.isNotBlank()) Text(match.overview)
        SourceLink("TMDB", match.sourceUrl, actions)
    }
}

// Button navigation skips the adjacent title. Include the target without repeating a page's generated label.
private fun Modifier.forCandidate(action: String, item: MetadataCandidate): Modifier = semantics {
    val identity = if (GamePage.forProvider(item.provider) != null) item.title
    else listOf(item.title, item.provider.label, item.externalId, item.language)
        .filter { it.isNotBlank() && it != "und" }.joinToString(" · ")
    contentDescription = "$action · $identity"
}

@Composable
private fun Candidate(item: MetadataCandidate, actions: Actions, button: @Composable () -> Unit) {
    val handler = LocalUriHandler.current
    SettingsPanel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Gap), verticalArrangement = Arrangement.spacedBy(Gap)) {
            Text(item.title, style = MaterialTheme.typography.titleMedium)
            if (item.description.isNotBlank()) Text(item.description)
            Text(listOf(item.provider.label, item.language, item.externalId).filter { it.isNotBlank() && it != "und" }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall)
            if (item.imageUrl != null || item.provider == ProviderId.MUSICBRAINZ) {
                val hint = when (item.provider) {
                    ProviderId.MUSICBRAINZ -> Res.string.metadata_album_hint
                    ProviderId.FREETOGAME -> Res.string.metadata_game_hint
                    else -> Res.string.metadata_tv_hint
                }
                Text(stringResource(hint), style = MaterialTheme.typography.bodySmall)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                button()
                val open = stringResource(Res.string.metadata_source, item.provider.label)
                TextButton({
                    actions.run(Res.string.metadata_browse_failed) {
                        require(item.sourceUrl.startsWith("https://"))
                        handler.openUri(item.sourceUrl)
                    }
                }, Modifier.forCandidate(open, item), enabled = !actions.busy) {
                    Text(open)
                }
                if (item.provider == ProviderId.TVMAZE) {
                    TextButton({
                        actions.run(Res.string.metadata_browse_failed) { handler.openUri("https://www.tvmaze.com/api#licensing") }
                    }, enabled = !actions.busy) { Text(stringResource(Res.string.metadata_tv_license)) }
                }
            }
        }
    }
}

@Composable
private fun artworkLabel(cover: Artwork) = when (cover.source) {
    ArtworkSource.SERVER -> stringResource(Res.string.art_server)
    ArtworkSource.FILE -> stringResource(Res.string.metadata_label_file)
    ArtworkSource.TMDB -> ProviderId.TMDB.label
    ArtworkSource.TVMAZE -> ProviderId.TVMAZE.label
    ArtworkSource.FREETOGAME -> ProviderId.FREETOGAME.label
    ArtworkSource.COVER_ART_ARCHIVE -> "Cover Art Archive"
    ArtworkSource.URL -> stringResource(Res.string.metadata_label_url)
}

@Composable
private fun Covers(
    ref: MediaRef,
    title: String,
    role: ArtworkRole,
    cover: Artwork?,
    linked: MetadataCandidate?,
    store: EnrichmentStore,
    service: MetadataService,
    saveImage: (suspend (ByteArray) -> Boolean)?,
    chooseImage: suspend () -> Artwork?,
    actions: Actions,
) {
    var url by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf<Artwork?>(null) }
    var dropped by remember { mutableStateOf(false) }
    val idle = !actions.busy
    val pending = preview
    val showing = pending ?: cover
    val roleLabel = stringResource(role.labelResource)
    val reselect = cover?.source == ArtworkSource.FILE && cover.bytes == null
    LaunchedEffect(pending) {
        actions.scroll.scrollTo(0)
        val expiry = pending?.expiresAtMillis ?: return@LaunchedEffect
        kotlinx.coroutines.delay((expiry - kotlin.time.Clock.System.now().toEpochMilliseconds()).coerceAtLeast(0))
        if (preview === pending) {
            preview = null
            actions.confirmation = null
            actions.error = Res.string.metadata_expired
        }
    }
    fun download(source: ArtworkSource, address: String) {
        val origin = linked?.takeIf { it.provider.coverSource == source }?.externalId
        actions.run(Res.string.metadata_download_failed) {
            val fetched = service.download(source, address)
            preview = if (source == ArtworkSource.COVER_ART_ARCHIVE || source == ArtworkSource.FREETOGAME)
                fetched.copy(linkedId = origin) else fetched
        }
    }
    val dropTarget = LocalArtworkDropTarget.current
    if (dropTarget != null && pending == null) {
        val decoder = LocalDecoder.current ?: remember { CoverDecoder() }
        dropTarget.Area(roleLabel, idle && actions.confirmation == null) { read ->
            if (!actions.busy && actions.confirmation == null && preview == null) {
                actions.run(Res.string.art_drop_invalid) {
                    val image = decoder.localFile(read())
                    dropped = true
                    preview = image
                }
            }
        }
    }
    if (showing != null) {
        if (showing.bytes != null) {
            val label = if (pending == null) roleLabel else stringResource(Res.string.metadata_cover_preview, roleLabel)
            CoverImage(showing, label, Modifier.fillMaxWidth().height(180.dp).testTag("artworkPreview"))
        } else {
            Text(stringResource(showing.availability), Modifier.testTag("artworkUnavailable"),
                color = if (reselect) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            if (reselect) Text(stringResource(Res.string.art_reselect_hint), style = MaterialTheme.typography.bodySmall)
        }
        Text(stringResource(Res.string.metadata_dimensions, artworkLabel(showing), showing.width, showing.height),
            style = MaterialTheme.typography.labelLarge)
        showing.url?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        if (linked != null && linked.provider.coverSource == showing.source) {
            SourceLink(linked.provider.label, linked.sourceUrl, actions)
        }
        if (showing.source == ArtworkSource.COVER_ART_ARCHIVE) {
            val release = showing.url?.substringBeforeLast('/')?.substringAfterLast('/')
            if (release != null && release.matches(Regex("[a-f0-9-]{36}"))) {
                SourceLink("Cover Art Archive", "https://musicbrainz.org/release/$release/cover-art", actions)
            }
        }
    }
    Text(stringResource(Res.string.metadata_image_info), style = MaterialTheme.typography.bodySmall)
    if (pending != null) {
        val restricted = pending.source == ArtworkSource.FREETOGAME || pending.source == ArtworkSource.COVER_ART_ARCHIVE
        var allowed by remember(pending) { mutableStateOf(false) }
        if (restricted) {
            Row(Modifier.fillMaxWidth().testTag("artworkRights").toggleable(
                value = allowed, enabled = idle, onValueChange = { allowed = it },
            ).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(allowed, null)
                Text(stringResource(Res.string.metadata_rights), Modifier.padding(start = 8.dp))
            }
        }
        val prompt = when {
            cover != null -> stringResource(Res.string.metadata_replace_cover_prompt, title, roleLabel, artworkLabel(cover))
            dropped -> stringResource(Res.string.art_drop_confirm, title, roleLabel)
            else -> null
        }
        val apply: suspend () -> Unit = {
            store.setArtwork(ref, pending, role)
            actions.close()
        }
        Button({
            if (prompt == null) actions.run(task = apply)
            else actions.confirmation = Confirmation(prompt,
                if (cover == null) Res.string.art_drop_save else Res.string.metadata_replace_cover, apply)
        }, Modifier.testTag("artworkApply"), enabled = idle && (!restricted || allowed)) {
            Text(if (cover == null) stringResource(Res.string.metadata_set, roleLabel)
                else stringResource(Res.string.metadata_replace_cover))
        }
        TextButton({ dropped = false; preview = null }, Modifier.testTag("artworkCancelPreview"), enabled = idle) {
            Text(stringResource(Res.string.cancel_label))
        }
        return
    }
    if (cover != null) {
        val prompt = stringResource(Res.string.metadata_remove_prompt, title, roleLabel, artworkLabel(cover))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
            val bytes = cover.bytes
            if (saveImage != null && cover.source == ArtworkSource.FILE && bytes != null) {
                val warning = stringResource(Res.string.original_warning, title, roleLabel)
                OutlinedButton({
                    actions.confirmation = Confirmation(warning, Res.string.original_export, {
                        val current = store.artwork(ref, role).first()
                        check(current?.source == ArtworkSource.FILE && bytes.contentEquals(current.bytes))
                        if (saveImage(bytes)) actions.notice = Res.string.original_saved
                    }, Res.string.original_failed)
                }, Modifier.testTag("artworkSaveOriginal"), enabled = idle) {
                    Text(stringResource(Res.string.original_export))
                }
            }
            if (cover.source == ArtworkSource.SERVER) Text(stringResource(Res.string.art_server_refresh))
            if (cover.source != ArtworkSource.FILE) cover.url?.let { address ->
                OutlinedButton({ download(cover.source, address) }, Modifier.testTag("artworkRetry"), enabled = idle) {
                    Text(stringResource(Res.string.metadata_retry))
                }
            }
            TextButton({
                actions.confirmation = Confirmation(prompt, Res.string.metadata_remove) {
                    store.removeArtwork(ref, role)
                    actions.close()
                }
            }, Modifier.testTag("artworkRemove"), enabled = idle) {
                Text(stringResource(Res.string.metadata_remove), color = MaterialTheme.colorScheme.error)
            }
        }
        HorizontalDivider()
    }
    Button({
        actions.run(Res.string.metadata_file_failed) { preview = chooseImage() }
    }, Modifier.testTag("artworkFile"), enabled = idle) {
        Text(stringResource(if (reselect) Res.string.art_reselect else Res.string.metadata_file))
    }
    when (linked?.provider) {
        ProviderId.TVMAZE -> linked.imageUrl?.let { address ->
            OutlinedButton({ download(ArtworkSource.TVMAZE, address) }, Modifier.testTag("artworkTVmaze"), enabled = idle) {
                Text(stringResource(Res.string.metadata_tv_download))
            }
        }
        ProviderId.FREETOGAME -> linked.imageUrl?.let { address ->
            SourceLink(linked.provider.label, linked.sourceUrl, actions)
            OutlinedButton({ download(ArtworkSource.FREETOGAME, address) }, Modifier.testTag("artworkGame"), enabled = idle) {
                Text(stringResource(Res.string.metadata_game_download))
            }
        }
        ProviderId.MUSICBRAINZ -> ReleaseChoices(linked.externalId, service, actions) {
            download(ArtworkSource.COVER_ART_ARCHIVE, it)
        }
        else -> Unit
    }
    OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth().testTag("artworkURL"),
        singleLine = true, enabled = idle, label = { Text(stringResource(Res.string.metadata_manual)) })
    Text(stringResource(Res.string.metadata_hint), style = MaterialTheme.typography.bodySmall)
    val address = url.trim()
    OutlinedButton({ download(ArtworkSource.URL, address) }, Modifier.testTag("artworkDownload"),
        enabled = idle && address.startsWith("https://") && address.length > 8 && address.none { it in "?#@" }) {
        Text(stringResource(Res.string.metadata_download))
    }
    HorizontalDivider()
    val prompt = stringResource(Res.string.metadata_clear_prompt)
    TextButton({
        actions.confirmation = Confirmation(prompt, Res.string.metadata_clear) {
            store.clearCache()
            actions.notice = Res.string.metadata_cleared
        }
    }, Modifier.testTag("artworkClear"), enabled = idle) {
        Text(stringResource(Res.string.metadata_clear))
    }
}

@Composable
private fun SourceLink(label: String, address: String, actions: Actions) {
    val handler = LocalUriHandler.current
    TextButton({
        actions.run(Res.string.metadata_browse_failed) {
            require(address.startsWith("https://"))
            handler.openUri(address)
        }
    }, enabled = !actions.busy) { Text(stringResource(Res.string.metadata_source, label)) }
}

@Composable
private fun ReleaseChoices(
    recordingId: String,
    service: MetadataService,
    actions: Actions,
    preview: (String) -> Unit,
) {
    var editions by remember(recordingId) { mutableStateOf<List<ReleaseCover>?>(null) }
    Text(stringResource(Res.string.metadata_album_info), style = MaterialTheme.typography.bodySmall)
    OutlinedButton({
        actions.run(Res.string.metadata_search_failed) { editions = service.releaseCovers(recordingId) }
    }, Modifier.testTag("artworkReleases"), enabled = !actions.busy) {
        Text(stringResource(Res.string.metadata_album_browse))
    }
    val options = editions ?: return
    if (options.isEmpty()) Text(stringResource(Res.string.metadata_album_none))
    for (edition in options) {
        SettingsPanel(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(Gap)) {
                Text(edition.title, style = MaterialTheme.typography.titleSmall)
                if (edition.edition.isNotEmpty()) Text(edition.edition)
                SourceLink("MusicBrainz", edition.sourceUrl, actions)
                OutlinedButton(
                    { preview(edition.imageUrl) },
                    Modifier.testTag("artworkRelease-" + edition.releaseId), enabled = !actions.busy,
                ) { Text(stringResource(Res.string.metadata_album_preview)) }
            }
        }
    }
}
