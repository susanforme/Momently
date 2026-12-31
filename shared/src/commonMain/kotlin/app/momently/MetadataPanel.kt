package app.momently

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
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

private data class Extras(
    val links: List<MetadataCandidate>,
    val cover: Artwork?,
    val identities: Map<ProviderId, String> = emptyMap(),
    val failed: Boolean = false,
) {
    val idOnly = identities - links.map { it.provider }.toSet()
    val count = links.size + idOnly.size
    fun idLabel(provider: ProviderId) = idOnly[provider]?.let { "${provider.label} · $it" }
}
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

internal class MetadataRequest(val page: StringResource, val dismiss: () -> Unit)

@Composable
internal fun MetadataPanel(
    ref: MediaRef,
    title: String,
    store: EnrichmentStore,
    service: MetadataService,
    saveImage: (suspend (ByteArray) -> Boolean)? = null,
    request: MetadataRequest? = null,
    chooseImage: suspend () -> Artwork?,
) {
    key(ref, store) { PanelBody(ref, title, store, service, saveImage, request, chooseImage) }
}

@Composable
private fun PanelBody(
    ref: MediaRef,
    title: String,
    store: EnrichmentStore,
    service: MetadataService,
    saveImage: (suspend (ByteArray) -> Boolean)?,
    request: MetadataRequest?,
    chooseImage: suspend () -> Artwork?,
) {
    var reload by remember { mutableIntStateOf(0) }
    val state = remember(reload) {
        combine(store.links(ref), store.artwork(ref), store.identities(ref)) { links, cover, identities ->
            Extras(links, cover, identities)
        }.catch { emit(Extras(emptyList(), null, failed = true)) }
    }.collectAsState(null).value
    if (state == null || state.failed) {
        val retry: @Composable () -> Unit = {
            StitchTextButton({ reload++ }) { Text(stringResource(Res.string.metadata_load_error)) }
        }
        if (request != null) SourceDialog(request.page, title, request.dismiss) {
            if (state == null) BusyBar(Modifier.fillMaxWidth()) else retry()
        } else if (state != null) retry()
        return
    }
    var dialog by remember { mutableStateOf<StringResource?>(null) }
    val cover = state.cover
    if (request == null) MetadataLaunchers(ref, title, state) { dialog = it }
    val page = request?.page ?: dialog ?: return
    SourceDialog(page, title, request?.dismiss ?: { dialog = null }) { actions ->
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
                    StitchChoice(item == role, { role = item }, { Text(stringResource(item.labelResource)) },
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
                                StitchTextButton({ attempt++ }, Modifier.testTag("artRoleRetry")) {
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

@Composable
private fun MetadataLaunchers(ref: MediaRef, title: String, state: Extras, open: (StringResource) -> Unit) {
    val cover = state.cover
    if (ref.kind == MediaKind.MOVIE || (ref.kind == MediaKind.SERIES && LocalMovieGallery.current)) {
        if (LocalMovieGallery.current && LocalShellCompact.current) {
            DesktopMovieGallery(ref) { open(Res.string.metadata_cover) }
        }
        MovieDetailRow(stringResource(Res.string.film_sources), stringResource(Res.string.film_source_count, state.count),
            "metadataOpen") { open(Res.string.metadata_sources) }
        if (LocalMovieGallery.current) {
            if (!LocalShellCompact.current) DesktopMovieGallery(ref) { open(Res.string.metadata_cover) }
        } else {
            val status = cover?.let { stringResource(it.availability) }.orEmpty()
            MovieDetailRow(stringResource(Res.string.metadata_cover), status, "artworkOpen") { open(Res.string.metadata_cover) }
        }
    } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Gap)) {
        if (cover?.bytes != null) {
            CoverImage(cover, title, Modifier.size(68.dp, 92.dp).testTag("artworkThumbnail"))
        }
        Column {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                StitchOutlinedButton({ open(Res.string.metadata_sources) }, Modifier.testTag("metadataOpen")) {
                    Text(stringResource(Res.string.metadata_count, state.count))
                }
                StitchOutlinedButton({ open(Res.string.metadata_cover) }, Modifier.testTag("artworkOpen")) {
                    Text(stringResource(Res.string.metadata_cover))
                }
            }
            if (cover != null) {
                Text(artworkLabel(cover) + " · " + stringResource(cover.availability),
                    style = MaterialTheme.typography.bodySmall)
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
            } catch (_: AlreadyLinked) {
                error = Res.string.add_linked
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
        StitchDialogSurface(Modifier.widthIn(max = 520.dp).imePadding(), shape = PanelShape) {
            Column(Modifier.fillMaxWidth().padding(Gutter), verticalArrangement = Arrangement.spacedBy(Gap)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(page), Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.titleLarge)
                    StitchTextButton(::back, Modifier.testTag("metadataClose"), enabled = idle) {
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
        StitchAlertDialog(
            scrollBody = false,
            onDismissRequest = ::back,
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(confirmation.question, Modifier.testTag("metadataQuestion"))
                    if (!idle) BusyBar(Modifier.fillMaxWidth())
                    actions.error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                StitchButton({ actions.run(confirmation.failure, confirmation.execute) }, Modifier.testTag("metadataConfirm"), enabled = idle) {
                    Text(stringResource(confirmation.label))
                }
            },
            dismissButton = {
                StitchTextButton(::back, Modifier.testTag("metadataCancel"), enabled = idle) {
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
    ProviderId.STEAM -> ArtworkSource.STEAM
    ProviderId.WIKIDATA, ProviderId.IGDB, ProviderId.STEAMGRIDDB -> null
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
    val links = state.links.sortedBy { metadataLanguageRank(it.language, preferred) }
    val coverRemoval = " " + stringResource(Res.string.metadata_linked_cover_removal)
    val idle = !actions.busy
    if (state.count > 0) {
        Text(stringResource(Res.string.metadata_linked), style = MaterialTheme.typography.titleSmall)
        val variants = links.groupingBy { it.provider }.eachCount()
        val unlink = stringResource(Res.string.metadata_unlink)
        @Composable
        fun unlinkButton(provider: ProviderId, id: String, name: String, modifier: Modifier) {
            val prompt = stringResource(Res.string.metadata_unlink_prompt, name) +
                (if ((variants[provider] ?: 0) > 1) stringResource(Res.string.metadata_all_languages) else "") +
                if (state.cover != null && provider.coverSource == state.cover.source) coverRemoval else ""
            StitchTextButton({
                actions.confirmation = Confirmation(prompt, Res.string.metadata_unlink) {
                    if (provider in state.idOnly) check(store.identities(ref).first()[provider] == id)
                    store.unlink(ref, provider)
                }
            }, modifier.testTag("metadataUnlink-$id"), enabled = idle) { Text(unlink) }
        }
        for (link in links) {
            Candidate(link, actions) {
                unlinkButton(link.provider, link.externalId, link.title, Modifier.forCandidate(unlink, link))
            }
        }
        // A restored or expired link can still identify the work without a usable catalog snapshot.
        for ((provider, id) in state.idOnly) {
            val label = checkNotNull(state.idLabel(provider))
            SettingsPanel(Modifier.fillMaxWidth().testTag("metadataIdOnly-$provider")) {
                Column(Modifier.padding(Gap), verticalArrangement = Arrangement.spacedBy(Gap)) {
                    Text(label, style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(Res.string.work_identity_only), style = MaterialTheme.typography.bodySmall)
                    unlinkButton(provider, id, label, Modifier.semantics { contentDescription = "$unlink · $label" })
                }
            }
        }
        HorizontalDivider()
    }
    val gameWiki = links.firstOrNull { it.provider == ProviderId.WIKIDATA && ref.kind == MediaKind.GAME }
    if (ref.kind == MediaKind.GAME && gameWiki == null && ProviderId.WIKIDATA !in state.idOnly) {
        val pages = links.filter { it.provider == ProviderId.STEAM || it.provider == ProviderId.IGDB }
        if (pages.isNotEmpty()) {
            WikiGameLookup(ref, title, pages, preferred, service, store, actions)
            HorizontalDivider()
        }
    }
    if (gameWiki != null) {
        var choices by remember(ref, gameWiki.externalId, preferred) { mutableStateOf<List<MetadataCandidate>?>(null) }
        StitchOutlinedButton({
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
                StitchTextButton({ choices = null }, Modifier.testTag("wikiHidePages"), enabled = idle) {
                    Text(stringResource(Res.string.game_page_hide))
                }
            }
            candidates.forEach { candidate ->
                Candidate(candidate, actions) {
                    val previous = links.firstOrNull { it.provider == candidate.provider }
                    val confirm = stringResource(Res.string.game_page_confirm, candidate.title, gameWiki.externalId)
                    val previousTitle = previous?.title ?: state.idLabel(candidate.provider)
                    val warning = if (previousTitle == null) "" else "\n" + stringResource(
                        Res.string.metadata_replace_prompt, previousTitle, candidate.title,
                    )
                    val label = if (previousTitle == null) Res.string.metadata_link else Res.string.metadata_replace
                    val action = stringResource(label)
                    StitchTextButton({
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
    val steamNames = remember(store, service, ref.kind) { if (ref.kind == MediaKind.GAME) SteamTitleLookup(store, service) else null }
    SearchSources(ref.kind, title, service, actions, steamNames = steamNames) { result, clear ->
        // Steam lookup labels are for review only. Store the canonical app page.
        val match = if (result.provider == ProviderId.STEAM) checkNotNull(GamePage.Steam.resolve(result.externalId)) else result
        val existing = links.filter { it.provider == match.provider }
        val previous = existing.firstOrNull {
            it.externalId != match.externalId || it.provider != ProviderId.WIKIDATA || it.language.equals(match.language, ignoreCase = true)
        }
        val changesCover = state.cover != null && match.provider.coverSource == state.cover.source &&
            (previous == null || previous.externalId != match.externalId || previous.imageUrl != match.imageUrl)
        val previousTitle = previous?.title ?: state.idLabel(match.provider)
        val prompt = stringResource(Res.string.metadata_replace_prompt, previousTitle.orEmpty(), match.title) +
            (if (existing.size > 1 && previous?.externalId != match.externalId) stringResource(Res.string.metadata_all_languages) else "") +
            if (changesCover) coverRemoval else ""
        val link: suspend () -> Unit = {
            val selected = if (match.provider == ProviderId.TMDB && match.screen?.complete != true)
                service.tmdbDetails(ref.kind, match) else match
            store.link(ref, selected)
            clear()
            actions.scroll.scrollTo(0)
        }
        val action = stringResource(if (previousTitle == null) Res.string.metadata_link else Res.string.metadata_replace)
        StitchOutlinedButton({
            if (previousTitle == null) actions.run(task = link)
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
        StitchOutlinedButton({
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
    StitchTextButton({ preview = null }, Modifier.testTag("wikiHideMatches"), enabled = !actions.busy) {
        Text(stringResource(Res.string.game_page_hide))
    }
    for (match in matches) {
        Candidate(match, actions) {
            val question = stringResource(Res.string.wiki_game_confirm, title, match.title, match.externalId, page.title)
            val link = stringResource(Res.string.metadata_link)
            StitchTextButton({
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
            StitchOutlinedButton({
                if (match.provider == ProviderId.TMDB && match.screen?.complete != true) actions.run(Res.string.metadata_search_failed) {
                    pick(service.tmdbDetails(MediaKind.MOVIE, match))
                } else pick(match)
            }, Modifier.testTag("pickMovie-" + match.externalId).forCandidate(action, match),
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
            val page = GamePage.forProvider(match.provider)
            val fillsTitle = title.isBlank() && (page == null || page.resolve(match.externalId)?.title != match.title)
            val action = stringResource(if (fillsTitle) Res.string.lookup_fill else Res.string.lookup_pick)
            StitchOutlinedButton({ pick(match) }, Modifier.testTag("pickSource-" + match.externalId).forCandidate(action, match),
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
    steamNames: SteamTitleLookup? = null,
    onCandidate: @Composable (MetadataCandidate, () -> Unit) -> Unit,
) {
    val screenKind = kind == MediaKind.MOVIE || kind == MediaKind.SERIES
    val providers = when (kind) {
        MediaKind.SERIES -> listOf(ProviderId.TVMAZE, ProviderId.WIKIDATA)
        MediaKind.MUSIC -> listOf(ProviderId.MUSICBRAINZ, ProviderId.WIKIDATA)
        MediaKind.GAME -> listOf(ProviderId.FREETOGAME, ProviderId.WIKIDATA) + GamePage.entries.map { it.provider }
        else -> listOf(ProviderId.WIKIDATA)
    }
    val connected by produceState(false, allowTmdb, screenKind, service) {
        if (allowTmdb && screenKind) value = try { service.hasTmdbToken() }
        catch (c: CancellationException) { throw c } catch (_: Exception) { false }
    }
    val enabled = LocalAppearance.current?.data?.get(kind) ?: kind.searchProviders()
    val defaultProvider = enabled.firstOrNull { it != ProviderId.TMDB || connected }
    var overrideProvider by remember(kind) { mutableStateOf<ProviderId?>(null) }
    val selected = overrideProvider ?: defaultProvider ?: providers.first()
    // Steam as a default provider searches titles. Explicit page selection still allows offline AppID linking.
    val page = GamePage.forProvider(selected)?.takeUnless { it == GamePage.Steam && overrideProvider == null }
    // A per-search override never changes the saved default or a linked snapshot.
    val preferred = preferredMetadataLanguage()
    var language by remember(preferred) { mutableStateOf(preferred) }
    // Keep one excess character so oversized links fail validation rather than silently changing IDs.
    val queryState = rememberTextFieldState(title.take(4097))
    val query = queryState.text.toString()
    val link = remember(page, query) { if (page == null) MediaLink.parse(query) else null }
    val problem = remember(link, query, kind, allowTmdb, enabled) {
        when {
            link == null && MediaLink.looksLikeLink(query) -> Res.string.link_invalid
            link == null && query.length > 256 -> Res.string.add_length
            link != null && link.kind != kind -> Res.string.link_wrong_kind
            link?.provider == ProviderId.TMDB && !allowTmdb -> Res.string.link_invalid
            link != null && link.provider !in enabled -> Res.string.link_disabled
            else -> null
        }
    }
    val provider = link?.takeIf { problem == null }?.provider ?: selected
    val tmdb = provider == ProviderId.TMDB
    var results by remember(provider, query, language, problem) { mutableStateOf<List<MetadataCandidate>?>(null) }
    val idle = !actions.busy

    FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
        providers.forEach {
            StitchChoice(!tmdb && provider == it, { overrideProvider = it }, { Text(it.label) },
                Modifier.testTag("metadataProvider-" + it.name), enabled = idle && (link == null || problem != null))
        }
        if (allowTmdb && screenKind) {
            StitchChoice(tmdb, { overrideProvider = ProviderId.TMDB }, { Text("TMDB") },
                Modifier.testTag("metadataTMDB"), enabled = idle && (link == null || problem != null))
        }
    }
    if (page != null) {
        var input by remember(page) { mutableStateOf("") }
        val candidate = remember(page, input) {
            val id = MediaLink.parse(input)?.takeIf { it.provider == page.provider }?.id
            page.resolve(id ?: input)
        }
        Text(stringResource(Res.string.game_page_hint), style = MaterialTheme.typography.bodySmall)
        StitchTextField(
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
    if (problem == null && (tmdb || provider == ProviderId.WIKIDATA)) {
        if (!tmdb) Text(stringResource(Res.string.metadata_unfiltered), style = MaterialTheme.typography.bodySmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap), verticalArrangement = Arrangement.Center) {
            Text(stringResource(Res.string.metadata_language), Modifier.align(Alignment.CenterVertically))
            StitchChoice(language == "en", { language = "en" }, { Text(stringResource(Res.string.metadata_english)) },
                Modifier.testTag("metadataLanguage-en"), enabled = idle)
            StitchChoice(language == "zh", { language = "zh" }, { Text(stringResource(Res.string.metadata_chinese)) },
                Modifier.testTag("metadataLanguage-zh"), enabled = idle)
        }
    }
    StitchSearch(queryState, stringResource(Res.string.metadata_query),
        Modifier.fillMaxWidth().testTag("metadataQuery"), enabled = idle,
        transform = InputTransformation { if (length > 4097) replace(4097, length, "") })
    if (problem != null) {
        Text(stringResource(problem), Modifier.testTag("metadataLinkProblem").semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        return
    }
    Text(if (link == null) stringResource(Res.string.link_hint) else "${link.provider.label} · ${link.id}",
        Modifier.testTag("metadataLinkHint"), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (tmdb && !connected) {
        Text(stringResource(Res.string.tmdb_setup), Modifier.testTag("tmdbSetup"))
        return
    }
    if (link == null) {
        if (provider == ProviderId.FREETOGAME) {
            Text(stringResource(Res.string.metadata_games_info), style = MaterialTheme.typography.bodySmall)
            SourceLink("FreeToGame", "https://www.freetogame.com/", actions)
        } else Text(stringResource(Res.string.metadata_send, provider.label), style = MaterialTheme.typography.bodySmall)
    }
    StitchButton({
        results = null
        actions.run(Res.string.metadata_search_failed) {
            if (link == null) {
                results = if (provider == ProviderId.STEAM) service.searchSteamGames(query.trim(), language)
                    else service.search(provider, kind, query.trim(), language)
            } else {
                val lookup = service.linkResult(link, language)
                val response = steamNames?.localizeSteamDraft(lookup, language) ?: lookup
                actions.error = response.error
                if (response.error == null) results = response.matches.map { it.candidate }
            }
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
            if (item.provider == ProviderId.TMDB) ScreenSummary(item)
            else if (item.imageUrl != null || item.provider == ProviderId.MUSICBRAINZ) {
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
                StitchTextButton({
                    actions.run(Res.string.metadata_browse_failed) {
                        require(item.sourceUrl.startsWith("https://"))
                        handler.openUri(item.sourceUrl)
                    }
                }, Modifier.forCandidate(open, item), enabled = !actions.busy) {
                    Text(open)
                }
                if (item.provider == ProviderId.TVMAZE) {
                    StitchTextButton({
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
    ArtworkSource.STEAM -> GameStore.STEAM.label
    ArtworkSource.EPIC -> GameStore.EPIC.label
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
                value = allowed, enabled = idle, role = androidx.compose.ui.semantics.Role.Checkbox, onValueChange = { allowed = it },
            ).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                StitchCheckbox(allowed, null, enabled = idle)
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
        StitchButton({
            if (prompt == null) actions.run(task = apply)
            else actions.confirmation = Confirmation(prompt,
                if (cover == null) Res.string.art_drop_save else Res.string.metadata_replace_cover, apply)
        }, Modifier.testTag("artworkApply"), enabled = idle && (!restricted || allowed)) {
            Text(if (cover == null) stringResource(Res.string.metadata_set, roleLabel)
                else stringResource(Res.string.metadata_replace_cover))
        }
        StitchTextButton({ dropped = false; preview = null }, Modifier.testTag("artworkCancelPreview"), enabled = idle) {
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
                StitchOutlinedButton({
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
                StitchOutlinedButton({ download(cover.source, address) }, Modifier.testTag("artworkRetry"), enabled = idle) {
                    Text(stringResource(Res.string.metadata_retry))
                }
            }
            StitchTextButton({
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
    StitchButton({
        actions.run(Res.string.metadata_file_failed) { preview = chooseImage() }
    }, Modifier.testTag("artworkFile"), enabled = idle) {
        Text(stringResource(if (reselect) Res.string.art_reselect else Res.string.metadata_file))
    }
    when (linked?.provider) {
        ProviderId.TVMAZE -> linked.imageUrl?.let { address ->
            StitchOutlinedButton({ download(ArtworkSource.TVMAZE, address) }, Modifier.testTag("artworkTVmaze"), enabled = idle) {
                Text(stringResource(Res.string.metadata_tv_download))
            }
        }
        ProviderId.FREETOGAME -> linked.imageUrl?.let { address ->
            SourceLink(linked.provider.label, linked.sourceUrl, actions)
            StitchOutlinedButton({ download(ArtworkSource.FREETOGAME, address) }, Modifier.testTag("artworkGame"), enabled = idle) {
                Text(stringResource(Res.string.metadata_game_download))
            }
        }
        ProviderId.MUSICBRAINZ -> ReleaseChoices(linked.externalId, service, actions) {
            download(ArtworkSource.COVER_ART_ARCHIVE, it)
        }
        else -> Unit
    }
    StitchTextField(url, { url = it }, Modifier.fillMaxWidth().testTag("artworkURL"),
        singleLine = true, enabled = idle, label = { Text(stringResource(Res.string.metadata_manual)) })
    Text(stringResource(Res.string.metadata_hint), style = MaterialTheme.typography.bodySmall)
    val address = url.trim()
    StitchOutlinedButton({ download(ArtworkSource.URL, address) }, Modifier.testTag("artworkDownload"),
        enabled = idle && address.startsWith("https://") && address.length > 8 && address.none { it in "?#@" }) {
        Text(stringResource(Res.string.metadata_download))
    }
    HorizontalDivider()
    val prompt = stringResource(Res.string.metadata_clear_prompt)
    StitchTextButton({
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
    StitchTextButton({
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
    StitchOutlinedButton({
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
                StitchOutlinedButton(
                    { preview(edition.imageUrl) },
                    Modifier.testTag("artworkRelease-" + edition.releaseId), enabled = !actions.busy,
                ) { Text(stringResource(Res.string.metadata_album_preview)) }
            }
        }
    }
}
