package app.momently

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.momently.media.*
import app.momently.data.providers.steamCover
import app.momently.data.providers.steamPreview
import app.momently.resources.*
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

internal data class AddMatch(val id: String, val title: String, val detail: String)

/** The editor owns validation and unsaved changes. Navigation must go through its close handler. */
internal class AddDraft(
    val kind: MediaKind, val title: String, val source: MetadataCandidate?,
    val facts: WikiFacts, val artist: String, val partial: Boolean,
) {
    var close: (() -> Unit)? = null
    var afterClose: (() -> Unit)? = null
    fun finish(fallback: () -> Unit) {
        val next = afterClose
        afterClose = null
        (next ?: fallback)()
    }
    fun leave(next: () -> Unit) {
        afterClose = next
        close?.invoke() ?: next()
    }
}

internal val LocalAddDraft = staticCompositionLocalOf<AddDraft?> { null }

/** Online candidates open in reading mode. Missing required fields stay editable. */
@Composable
internal fun EditCandidateDetails(): Boolean {
    if (LocalAddDraft.current?.source == null) return true
    var expanded by rememberSaveable { mutableStateOf(false) }
    StitchTextButton({ expanded = !expanded }, Modifier.testTag("editAddDetails")) {
        Text(stringResource(if (expanded) Res.string.add_collapse else Res.string.add_change))
        StitchIcon(if (expanded) Glyph.Close else Glyph.ChevronRight, Modifier.size(16.dp))
    }
    return expanded
}

@Composable
internal fun EditorSurface(
    dismiss: () -> Unit, modifier: Modifier, movie: Boolean = false,
    content: @Composable () -> Unit,
) {
    val draft = LocalAddDraft.current
    if (draft != null) {
        SideEffect { draft.close = dismiss }
        Box(Modifier.fillMaxSize()) { content() }
    } else Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = !movie)) {
        StitchDialogSurface(modifier, shape = if (movie) MaterialTheme.shapes.extraLarge else PanelShape,
            content = content)
    }
}

@Composable
internal fun AddRecordHint(kind: MediaKind, watched: Boolean = false) {
    val hint = when (kind) {
        MediaKind.MOVIE -> if (watched) Res.string.movie_status_only else Res.string.add_watch_later
        MediaKind.SERIES -> Res.string.add_watch_later
        MediaKind.GAME -> Res.string.add_play_later
        MediaKind.MUSIC -> Res.string.add_listen_later
    }
    Text(stringResource(hint), Modifier.testTag(if (watched) "movieStatusOnly" else "addRecordHint"),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun AddForm(
    draft: AddDraft, valid: Boolean, saving: Boolean, tag: String,
    cancel: () -> Unit, save: () -> Unit, content: @Composable ColumnScope.() -> Unit,
) {
    val compact = LocalShellCompact.current
    val gutter = if (compact) 16.dp else 24.dp
    val moviePreview = !compact && draft.kind == MediaKind.MOVIE && draft.source != null
    // A cancelled switch must never be replayed by a later cancel action.
    SideEffect { draft.afterClose = null }
    val colors = MaterialTheme.colorScheme
    val scroll = rememberScrollState()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val pin = maxHeight >= 260.dp * layoutFontScale
        val frame = if (pin) Modifier.height(maxHeight) else Modifier
        Column(Modifier.stitchVerticalScroll(if (pin) rememberScrollState() else scroll).then(frame)) {
            Column((if (pin) Modifier.weight(1f).stitchVerticalScroll(scroll) else Modifier)
                .fillMaxWidth().padding(gutter), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                draft.source?.let { source ->
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        CandidateImage(draft.kind, source, Modifier.width(if (compact || moviePreview) 80.dp else 96.dp).aspectRatio(when { moviePreview -> 2f / 3f; draft.kind == MediaKind.MUSIC -> 1f; else -> .7f }).clip(PanelShape))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            val handler = LocalUriHandler.current
                            var unavailable by remember { mutableStateOf(false) }
                            val label = stringResource(Res.string.metadata_source, source.provider.label)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically) {
                                val badge = if (moviePreview) Modifier.background(colors.surfaceContainerLow,
                                    MaterialTheme.shapes.extraSmall).padding(horizontal = 8.dp, vertical = 2.dp) else Modifier
                                Text(if (moviePreview) source.provider.label else stringResource(Res.string.add_note, source.provider.label),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (moviePreview) colors.onSurfaceVariant else colors.primary,
                                    modifier = Modifier.weight(1f, fill = false).testTag("entrySource")
                                        .clickable(onClickLabel = label) {
                                            unavailable = runCatching {
                                                require(source.sourceUrl.startsWith("https://"))
                                                handler.openUri(source.sourceUrl)
                                            }.isFailure
                                        }.then(badge))
                                if (moviePreview) StitchTextButton(cancel, Modifier.testTag("addBack"), enabled = !saving) {
                                    StitchIcon(Glyph.Back, Modifier.size(15.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(stringResource(Res.string.add_back), style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            if (unavailable) Hint(Res.string.metadata_browse_failed)
                            Text(source.title, style = if (moviePreview) MaterialTheme.typography.headlineLarge
                                else MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
                            if (source.provider == ProviderId.TMDB) ScreenSummary(source)
                            val info = draft.facts
                            val caption = listOfNotNull(info.originalTitles.firstOrNull(), info.dates.minOrNull()?.year?.toString(),
                                draft.artist.ifBlank { null })
                            if (caption.isNotEmpty()) Text(caption.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
                            if (info.genres.isNotEmpty()) Text(info.genres.joinToString(" / "), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (draft.facts.directors.isNotEmpty() || source.description.isNotBlank()) {
                        val panel = if (moviePreview) Modifier.fillMaxWidth().background(colors.surfaceContainerLow, PanelShape)
                            .padding(14.dp) else Modifier
                        Column(panel, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (draft.facts.directors.isNotEmpty()) {
                                Text(stringResource(Res.string.movie_directors) + "  " + draft.facts.directors.joinToString(),
                                    style = if (moviePreview) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodyMedium)
                            }
                            if (source.description.isNotBlank()) {
                                var more by remember { mutableStateOf(false) }
                                Text(source.description, Modifier.clickable { more = !more }, maxLines = if (more) Int.MAX_VALUE else 4,
                                    overflow = TextOverflow.Ellipsis, style = if (moviePreview) MaterialTheme.typography.bodySmall
                                    else MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                            }
                        }
                    }
                    if (draft.partial) Text(stringResource(Res.string.add_partial), style = MaterialTheme.typography.bodySmall)
                    if (!moviePreview) HorizontalDivider()
                }
                content()
                if (draft.kind != MediaKind.MOVIE) AddRecordHint(draft.kind)
            }
            HorizontalDivider()
            Row(Modifier.fillMaxWidth().padding(horizontal = gutter, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
                if (!moviePreview && (!compact || draft.source == null)) StitchOutlinedButton(cancel, Modifier.testTag("cancelEntry").heightIn(min = 48.dp), enabled = !saving, shape = PanelShape) {
                    Text(stringResource(Res.string.cancel_label))
                }
                StitchButton(save, (if (compact) Modifier.weight(1f) else Modifier).testTag(tag).heightIn(min = 48.dp),
                    enabled = valid && !saving, shape = PanelShape) {
                    Text(stringResource(Res.string.add_join))
                }
            }
        }
    }
}

private val candidateSlots = Semaphore(2)

@Composable
private fun CandidateImage(kind: MediaKind, source: MetadataCandidate, modifier: Modifier) {
    val data = LocalAppearance.current?.data
    val steam = source.provider == ProviderId.STEAM
    val url = if (steam) steamCover(source.externalId) else source.imageUrl
    val origin = when (source.provider) {
        ProviderId.STEAM -> ArtworkSource.STEAM
        ProviderId.TMDB -> ArtworkSource.TMDB
        ProviderId.TVMAZE -> ArtworkSource.TVMAZE
        ProviderId.FREETOGAME -> ArtworkSource.FREETOGAME
        else -> null
    }
    if (data?.autoCovers != true || source.provider !in data[kind] || origin == null || url == null) {
        ArtworkFallback(kind, source.title, modifier)
        return
    }
    val service = LocalSources.current.service
    // A changing URL must clear the previous bitmap immediately, even for the same catalog ID.
    // Keep only a small preview for the lifetime of the result. No library writes or disk cache.
    val language = preferredMetadataLanguage()
    val image by key(service, origin, source.externalId, url, language) {
        produceState<ImageBitmap?>(null) {
            try {
                val (bitmap, deadline) = candidateSlots.withPermit {
                    val art = if (steam) service.steamPreview(source.externalId, language) else service.download(origin, url)
                    art.thumbnail() to art.expiresAtMillis
                }
                val remaining = deadline?.minus(Clock.System.now().toEpochMilliseconds())
                if (remaining != null && remaining <= 0) return@produceState
                value = bitmap
                if (remaining != null) {
                    delay(remaining)
                    value = null
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                value = null
            }
        }
    }
    val bitmap = image
    if (bitmap == null) ArtworkFallback(kind, source.title, modifier)
    else Image(bitmap, contentDescription = null, contentScale = ContentScale.Fit,
        modifier = modifier.testTag("candidateCover-${source.externalId}"))
}

@Composable
internal fun UnifiedAdd(
    kind: MediaKind, label: StringResource, dismiss: () -> Unit, open: (String) -> Unit,
    introduction: (@Composable (String) -> Unit)? = null,
    local: (String) -> List<AddMatch>, onCreated: (String) -> Unit = open,
    addEdition: ((String) -> Unit)? = null,
    editor: @Composable (created: (String) -> Unit, close: () -> Unit) -> Unit,
) {
    val compact = LocalShellCompact.current
    val colors = MaterialTheme.colorScheme
    val data = LocalAppearance.current?.data
    val providers = data?.get(kind).orEmpty()
    val language = preferredMetadataLanguage()
    val sources = LocalSources.current
    val field = rememberTextFieldState()
    val query = field.text.toString().trim()
    val composing = field.composition != null
    var settings by rememberSaveable { mutableStateOf(false) }
    var previous by rememberSaveable { mutableStateOf("") }
    var attempts by remember(query, providers, language, settings, composing) { mutableIntStateOf(0) }
    val link = remember(query) { MediaLink.parse(query) }
    val linkError = remember(query, kind, providers) {
        when {
            link == null && MediaLink.looksLikeLink(query) -> Res.string.link_invalid
            link == null -> null
            link.kind != kind -> Res.string.link_wrong_kind
            link.provider !in providers -> Res.string.link_disabled
            else -> null
        }
    }
    val send = providers.isNotEmpty() && !composing && !settings && linkError == null &&
        (link != null || query.length in 1..256 && (attempts > 0 || (data?.automatic == true && query != previous)))
    var rows by remember(query, providers, language, send, attempts) { mutableStateOf<List<EntrySuggestion>?>(null) }
    var error by remember(query, providers, language, send, attempts) { mutableStateOf<StringResource?>(null) }
    val listScroll = rememberScrollState()
    val selected = rememberDraftSource()
    var manual by rememberSaveable { mutableStateOf<String?>(null) }
    var suggestion by remember { mutableStateOf<EntrySuggestion?>(null) }
    var waiting by remember { mutableStateOf(false) }
    var partial by remember { mutableStateOf(false) }
    val chosen = selected.value
    val confirming = manual != null || chosen != null
    val draft = remember(chosen, manual, suggestion, partial) {
        val facts = suggestion?.facts ?: WikiFacts()
        val dates = facts.dates.filter { it.year in 1..9999 }
        AddDraft(kind, chosen?.title ?: manual.orEmpty(), chosen, facts.copy(dates = dates),
            suggestion?.artist.orEmpty(), partial || dates.size != facts.dates.size)
    }
    val receipt = LocalAddReceipt.current
    fun configure() {
        previous = query
        settings = true
    }
    fun reset() {
        manual = null
        selected.value = null
        suggestion = null
        waiting = false
        partial = false
    }
    fun navigate(next: () -> Unit) {
        if (confirming && !waiting) draft.leave(next) else next()
    }
    fun back() {
        when {
            settings -> settings = false
            confirming -> navigate(::reset)
            else -> dismiss()
        }
    }
    fun select(item: EntrySuggestion) = navigate {
        reset()
        suggestion = item
        selected.value = item.candidate
        waiting = item.candidate.provider == ProviderId.TMDB && item.candidate.screen?.complete != true ||
            item.candidate.provider == ProviderId.WIKIDATA && (kind == MediaKind.MOVIE || kind == MediaKind.GAME)
    }

    LaunchedEffect(query, providers, language, send, attempts) {
        if (!send) return@LaunchedEffect
        if (attempts == 0) delay(400)
        val result = if (link != null) sources.steamNames.localizeSteamDraft(sources.service.linkResult(link, language), language)
            else sources.service.searchSelected(providers, kind, query, language)
        ensureActive()
        rows = result.matches
        error = result.error
    }
    LaunchedEffect(chosen, waiting) {
        if (!waiting || chosen == null) return@LaunchedEffect
        try {
            if (chosen.provider == ProviderId.TMDB) {
                val full = sources.service.tmdbDetails(kind, chosen)
                ensureActive()
                selected.value = full
                suggestion = EntrySuggestion(full)
            } else {
                val locale = chosen.language.substringBefore('-').takeIf { it == "zh" || it == "en" } ?: language
                val facts = sources.service.wikiFacts(kind, chosen.externalId, locale)
                ensureActive()
                suggestion = EntrySuggestion(chosen, facts = facts)
            }
        } catch (c: CancellationException) { throw c }
        catch (_: Exception) { ensureActive(); partial = true }
        waiting = false
    }
    LaunchedEffect(query) {
        if (query != previous) previous = ""
        listScroll.scrollTo(0)
    }
    val ids = rows.orEmpty().groupBy({ it.candidate.provider }, { it.candidate.externalId })
    val owners = if (ids.isEmpty()) emptyMap() else key(kind, ids, attempts) {
        val linked by remember(sources) {
            val queries = ids.map { (source, keys) -> sources.store.owners(kind, source, keys) }
            combine(queries) { lists -> ids.keys.zip(lists.toList()).toMap() }
                .catch { error = Res.string.shelf_load_error }
        }.collectAsState(null)
        linked
    }
    // Offer a ready-to-save draft for a new ID. Never replace an editor or bypass the owner check.
    LaunchedEffect(link, rows, owners, error) {
        if (link != null && error == null && !confirming && owners != null && owners[link.provider]?.isEmpty() == true) {
            rows?.singleOrNull()?.let(::select)
        }
    }
    Dialog(onDismissRequest = ::back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val frame = if (compact) Modifier.fillMaxSize() else Modifier.padding(24.dp).widthIn(max = 900.dp)
            .heightIn(max = 640.dp).fillMaxSize()
        PageSurface(frame.safeDrawingPadding().imePadding().testTag("unifiedAdd"),
            shape = RoundedCornerShape(if (compact) 0.dp else 16.dp), fullPage = compact,
            border = if (compact) null else BorderStroke(1.dp, colors.outlineVariant)) {
            Column {
                Row(Modifier.fillMaxWidth().padding(horizontal = if (compact) 12.dp else 20.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (compact || settings || confirming && (kind != MediaKind.MOVIE || chosen == null || waiting)) StitchIconButton(::back, Modifier.testTag("addBack")) {
                        val description = stringResource(if (confirming) Res.string.add_back else Res.string.server_up)
                        StitchIcon(Glyph.Back, Modifier.semantics { contentDescription = description })
                    }
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(if (settings) Res.string.add_setup else label), Modifier.semantics { heading() },
                            style = MaterialTheme.typography.titleLarge)
                        if (!compact && !settings && kind == MediaKind.MOVIE && chosen != null && chosen.provider in providers) {
                            Row(Modifier.weight(1f, fill = false)
                                .background(colors.surfaceContainerLow, MaterialTheme.shapes.small)
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                Box(Modifier.size(6.dp).background(colors.primary, androidx.compose.foundation.shape.CircleShape))
                                Text(chosen.provider.label + " · " + stringResource(Res.string.add_source_ready), Modifier.testTag("addActiveProvider"),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.onSurfaceVariant,
                                    style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    if (!settings && !confirming && data != null) {
                        val action = stringResource(Res.string.add_source_hint)
                        StitchTextButton(::configure, Modifier.testTag("addSettings").semantics { contentDescription = action }) {
                            StitchIcon(Glyph.Settings, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(when (providers.size) {
                                0 -> stringResource(Res.string.data_local)
                                1 -> providers.single().label
                                else -> stringResource(Res.string.data_count, providers.size)
                            })
                        }
                    }
                    if (!compact && !settings) StitchIconButton({ navigate(dismiss) }, Modifier.testTag("closeAddMovie")) {
                        val close = stringResource(Res.string.metadata_close)
                        StitchIcon(Glyph.Close, Modifier.semantics { contentDescription = close })
                    }
                }
                HorizontalDivider()
                if (settings) {
                    Column(Modifier.fillMaxSize().stitchVerticalScroll(rememberScrollState()).padding(Gutter),
                        verticalArrangement = Arrangement.spacedBy(Gap)) {
                        DataSettings()
                    }
                } else Row(Modifier.weight(1f)) {
                    if (!compact || !confirming) {
                        SearchPane(kind, field, listScroll, confirming, providers, link, linkError, send, error, rows, owners, chosen,
                            local, introduction, setup = if (data != null && !confirming) ::configure else null,
                            search = { attempts++ }, select = ::select,
                            show = { id -> navigate { open(id); dismiss() } },
                            edition = addEdition?.let { start -> { id -> navigate { dismiss(); start(id) } } },
                            manual = { navigate { reset(); manual = query } })
                        if (!compact) VerticalDivider()
                    }
                    if (!compact || confirming) Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                        when {
                            waiting -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                BusySpinner(Modifier.size(28.dp))
                                Hint(Res.string.add_loading)
                                StitchTextButton({ waiting = false; partial = true }) { Text(stringResource(Res.string.add_skip)) }
                            }
                            confirming -> key(chosen, manual) {
                                CompositionLocalProvider(
                                    LocalAddDraft provides draft,
                                    LocalOpenDuplicate provides { id -> open(id); dismiss() },
                                ) {
                                    editor({ id ->
                                        receipt?.added(MediaRef(kind, id))
                                        onCreated(id)
                                        dismiss()
                                    }, { draft.finish(::reset) })
                                }
                            }
                            else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                StitchIcon(Glyph.Search, Modifier.size(36.dp), colors.outline)
                                Spacer(Modifier.height(12.dp))
                                Hint(Res.string.add_help)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchPane(
    kind: MediaKind, field: TextFieldState, listScroll: ScrollState, confirming: Boolean,
    providers: List<ProviderId>, link: MediaLink?, linkError: StringResource?, send: Boolean, error: StringResource?, rows: List<EntrySuggestion>?,
    owners: Map<ProviderId, List<CandidateOwner>>?, chosen: MetadataCandidate?, local: (String) -> List<AddMatch>,
    introduction: (@Composable (String) -> Unit)?,
    setup: (() -> Unit)?, search: () -> Unit, select: (EntrySuggestion) -> Unit,
    show: (String) -> Unit, edition: ((String) -> Unit)?, manual: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    val compact = LocalShellCompact.current
    val colors = MaterialTheme.colorScheme
    val query = field.text.toString().trim()
    val composing = field.composition != null
    val panel = if (compact) Modifier.fillMaxWidth() else Modifier.width(360.dp).background(colors.surfaceContainerLow)
    BoxWithConstraints(panel.fillMaxHeight()) {
        val pinned = maxHeight >= 260.dp * layoutFontScale
        val frame = if (pinned) Modifier.height(maxHeight) else Modifier
        Column(Modifier.stitchVerticalScroll(rememberScrollState()).then(frame)) {
            StitchSearch(field, stringResource(when (kind) {
                MediaKind.GAME -> Res.string.link_game
                MediaKind.MOVIE -> Res.string.link_movie
                MediaKind.SERIES -> Res.string.link_series
                MediaKind.MUSIC -> Res.string.link_music
            }),
                Modifier.padding(16.dp).fillMaxWidth().testTag("addQuery").focusRequester(focus))
            LaunchedEffect(confirming) {
                if (!confirming) { withFrameNanos { }; focus.requestFocus() }
            }
            Column((if (pinned) Modifier.weight(1f).stitchVerticalScroll(listScroll) else Modifier).fillMaxWidth().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {

                if (!confirming && link == null && linkError == null) introduction?.invoke(query)
                if (query.isNotBlank() && link == null && linkError == null) {
                    val found = remember(local, query) { local(query) }
                    SectionLabel(Res.string.add_here, found.size.toString())
                    if (found.isEmpty()) Hint(Res.string.add_none)
                    var limit by remember(query) { mutableIntStateOf(8) }
                    found.take(limit).forEach { match ->
                        key(match.id) {
                            MatchRow(kind, match.title, match.detail, localId = match.id) { show(match.id) }
                            if (edition != null) StitchTextButton({ edition(match.id) }, Modifier.testTag("localEdition-" + match.id)) {
                                Text(stringResource(Res.string.edition_add))
                            }
                        }
                    }
                    if (found.size > limit) StitchTextButton({ limit += 8 }) { Hint(Res.string.add_more) }
                }
                SectionLabel(Res.string.add_remote, link?.provider?.label ?: providers.joinToString(" · ") { it.label })
                when {
                    linkError != null -> Hint(linkError)
                    providers.isEmpty() -> {
                        Hint(Res.string.add_off)
                        if (setup != null) StitchTextButton(setup) {
                            Text(stringResource(Res.string.add_setup))
                        }
                    }
                    query.isEmpty() -> Hint(Res.string.add_start)
                    link == null && query.length > 256 -> Hint(Res.string.add_length)
                    !send || error != null -> {
                        error?.let { Hint(it) }
                        StitchButton(search, Modifier.testTag("addSearchNow"), enabled = !composing && (link != null || query.length <= 256)) {
                            Text(stringResource(if (error != null) Res.string.server_retry else Res.string.add_search_current))
                        }
                    }
                }
                if (send && (error == null || !rows.isNullOrEmpty() && owners != null)) when {
                    rows == null || owners == null -> BusyBar(Modifier.fillMaxWidth())
                    rows.isEmpty() -> Hint(Res.string.metadata_none)
                    else -> {
                        if (link == null && ProviderId.WIKIDATA in providers) Hint(Res.string.metadata_unfiltered)
                        if (ProviderId.TVMAZE in providers && (link == null || link.provider == ProviderId.TVMAZE)) Hint(Res.string.metadata_tv_license)
                        rows.forEach { item ->
                            val c = item.candidate
                            val linked = owners[c.provider].orEmpty().filter { it.externalId == c.externalId }
                            val active = linked.firstOrNull { !it.trashed }
                            val trashed = linked.isNotEmpty() && active == null
                            key(c.provider, c.externalId) {
                                MatchRow(kind, c.title, c.description, selected = chosen?.provider == c.provider && chosen.externalId == c.externalId,
                                    localId = active?.id, source = c, trashed = trashed) {
                                    if (active != null) show(active.id) else select(item)
                                }
                                if (active != null && edition != null) {
                                    StitchTextButton({ edition(active.id) }, Modifier.testTag("linkedEdition-" + c.externalId)) {
                                        Text(stringResource(Res.string.edition_add))
                                    }
                                }
                                if (linked.isNotEmpty() && kind == MediaKind.GAME) {
                                    StitchTextButton({ select(item) }) { Text(stringResource(Res.string.add_game_version)) }
                                }
                            }
                        }
                    }
                }
            }
            HorizontalDivider()
            if (link == null && linkError == null) StitchTextButton(manual, Modifier.fillMaxWidth().padding(6.dp)
                .heightIn(min = 48.dp).testTag("addManual")) {
                StitchIcon(Glyph.Plus)
                Text(stringResource(Res.string.add_hand))
            }
        }
    }
}

@Composable
private fun Hint(text: StringResource) {
    Text(stringResource(text), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
}

@Composable
private fun SectionLabel(text: StringResource, extra: String) {
    Text(stringResource(text) + if (extra.isEmpty()) "" else "  ·  $extra",
        Modifier.semantics { heading() }, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun MatchRow(
    kind: MediaKind, title: String, detail: String, localId: String? = null,
    source: MetadataCandidate? = null, selected: Boolean = false, trashed: Boolean = false, action: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val fill = if (selected) colors.surfaceContainerHigh else colors.surfaceContainerLowest
    Surface(action, Modifier.fillMaxWidth().testTag(if (source == null) "addExisting-$localId" else "addResult-${source.externalId}"),
        enabled = !trashed, color = fill, shape = PanelShape,
        border = BorderStroke(1.dp, if (selected) colors.primary else colors.outlineVariant)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val cover = Modifier.width(44.dp).height(if (kind == MediaKind.MUSIC) 44.dp else 62.dp).clip(MaterialTheme.shapes.small)
            if (localId != null) MediaArtwork(MediaRef(kind, localId), title, cover)
            else if (source != null && (source.imageUrl != null || source.provider == ProviderId.STEAM)) CandidateImage(kind, source, cover)
            else ArtworkFallback(kind, title, cover)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (source != null) Text(source.provider.label, style = MaterialTheme.typography.labelSmall, color = colors.primary)
                val screen = source?.screen
                if (screen != null) {
                    val caption = listOf(screen.original.takeUnless { it == title }.orEmpty(), screen.date.take(4))
                        .filter(String::isNotBlank).joinToString(" · ")
                    if (caption.isNotBlank()) Text(caption, style = MaterialTheme.typography.bodySmall)
                    ScreenScore(screen)
                } else if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodySmall,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, color = colors.onSurfaceVariant)
                if (localId != null || trashed) Text(stringResource(if (trashed) Res.string.add_trash else Res.string.add_in),
                    color = colors.primary, style = MaterialTheme.typography.labelSmall)
            }
            StitchIcon(if (selected) Glyph.Check else Glyph.ChevronRight, Modifier.size(18.dp))
        }
    }
}
