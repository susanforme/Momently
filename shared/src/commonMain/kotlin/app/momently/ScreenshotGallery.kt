package app.momently

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okio.ByteString.Companion.toByteString
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private enum class ShotAction { Move, Remove, Purge }

private class GalleryState(private val scope: CoroutineScope, initialGameId: String?) {
    var game by mutableStateOf(initialGameId)
    var showFilters by mutableStateOf(false)
    var platform by mutableStateOf<String?>(null)
    var date by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)
    var error by mutableStateOf<StringResource?>(null)
    var changes by mutableIntStateOf(0)
    var selection by mutableStateOf(emptySet<String>())
    var action by mutableStateOf<ShotAction?>(null)
    var undo by mutableStateOf(emptySet<String>())
    var preview by mutableStateOf(emptyList<ScreenshotChoice>())
    var detail by mutableStateOf<Screenshot?>(null)
    var progress by mutableIntStateOf(0)

    fun run(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        changes = 0
        scope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = Res.string.shot_failed
            } finally {
                progress = 0
                busy = false
            }
        }
    }

    fun selectFiles(library: ScreenshotLibrary, read: suspend () -> List<ScreenshotFile>?) = run {
        val batch = read() ?: return@run
        if (batch.isEmpty()) error = Res.string.shot_no_files
        else preview = screenshotChoices(batch, library.games.first(), game)
    }

    fun clearSelection() {
        selection = emptySet()
        action = null
    }

    fun back(dismiss: () -> Unit) {
        if (busy) return
        error = null
        changes = 0
        when {
            detail != null -> detail = null
            preview.isNotEmpty() -> preview = emptyList()
            action != null -> action = null
            selection.isNotEmpty() -> clearSelection()
            else -> dismiss()
        }
    }
}

@Composable
internal fun ScreenshotGallery(
    library: ScreenshotLibrary,
    files: BackupFiles,
    initialGameId: String? = null,
    initialShot: Screenshot? = null,
    dismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val state = remember(library, initialGameId, initialShot?.id) {
        GalleryState(scope, initialGameId).apply {
            detail = initialShot?.takeIf { it.draft.gameId == initialGameId }
        }
    }
    var trash by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    val data by produceState<Result<Pair<List<ScreenshotGame>, List<Screenshot>>>?>(null, library, trash, refresh) {
        value = null
        try {
            val rows = if (trash) library.removed() else library.list()
            library.games.combine(rows) { games, shots -> games to shots }.collect { value = Result.success(it) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            value = Result.failure(error)
        }
    }
    fun back() = state.back(dismiss)
    val detail = state.detail
    GameToolPage(::back, blocked = state.busy) {
        val compact = LocalShellCompact.current
        Surface(Modifier.fillMaxSize().safeDrawingPadding().imePadding().testTag("shotGallery"),
            color = MaterialTheme.colorScheme.surfaceContainerLowest) {
            Column {
                val games = data?.getOrNull()?.first
                val current = games?.find { it.id == state.game }
                val picker = files as? ScreenshotPicker
                val title = when {
                    detail != null -> detail.draft.fileName
                    state.preview.isNotEmpty() -> stringResource(Res.string.shot_preview)
                    trash -> stringResource(Res.string.shot_trash)
                    compact -> listOfNotNull(stringResource(Res.string.v2_shots_compact), current?.title).joinToString(" · ")
                    else -> stringResource(Res.string.v2_shots_local)
                }
                Row(Modifier.fillMaxWidth().heightIn(min = if (compact) 56.dp else 64.dp)
                    .padding(start = if (compact) 2.dp else 18.dp, end = if (compact) 16.dp else 24.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val returnLabel = stringResource(Res.string.server_up)
                    StitchIconButton(::back, Modifier.size(if (compact) 48.dp else 32.dp).testTag("shotBack").semantics { contentDescription = returnLabel },
                        enabled = !state.busy) { StitchIcon(Glyph.Back) }
                    Text(title, Modifier.weight(1f).semantics { heading() },
                        style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                        maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    if (compact && detail == null && !trash && state.preview.isEmpty() && state.selection.isEmpty()) {
                        val filters = stringResource(Res.string.query_filters)
                        StitchIconToggleButton(state.showFilters, { state.showFilters = it },
                            Modifier.testTag("shotFilters").semantics { contentDescription = filters }) {
                            StitchIcon(Glyph.Filter)
                        }
                    }
                    if (detail == null && !trash && state.preview.isEmpty() && state.selection.isEmpty() && picker != null) {
                        val enabled = !state.busy && !games.isNullOrEmpty()
                        if (!compact) picker.steamFolderPicker?.let { scan ->
                            StitchOutlinedButton({ state.selectFiles(library, scan) }, Modifier.testTag("shotScan"),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                enabled = enabled, shape = PanelShape) {
                                ArchivePlatformLogo("Steam", Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(Res.string.v2_shots_folder), style = MaterialTheme.typography.labelMedium)
                            }
                        }
                        val pickLabel = when {
                            compact -> Res.string.v2_shots_pick
                            picker.screenshotDrop != null -> Res.string.shot_drop_pick
                            else -> Res.string.v2_shots_files
                        }
                        SettingsAction(stringResource(pickLabel), "shotPick", if (compact) null else Glyph.Plus,
                            filled = true, enabled = enabled, condensed = compact) { state.selectFiles(library, picker::pickScreenshots) }
                    }
                }
                HorizontalDivider()
                val status = Modifier.padding(horizontal = 16.dp).semantics { liveRegion = LiveRegionMode.Polite }
                if (state.busy || data == null) BusyBar(Modifier.fillMaxWidth())
                if (state.progress > 0) Text(stringResource(Res.string.shot_progress, state.progress), status)
                if (state.changes > 0) Text(stringResource(Res.string.manage_done, state.changes), status)
                state.error?.let { Text(stringResource(it), status, color = MaterialTheme.colorScheme.error) }
                if (data?.isFailure == true) {
                    Text(stringResource(Res.string.shot_failed), status)
                    StitchTextButton({ refresh++ }) { Text(stringResource(Res.string.library_retry)) }
                }
                data?.getOrNull()?.let { (games, shots) ->
                    when {
                        detail != null -> ScreenshotDetail(library, files, detail, state)
                        state.preview.isNotEmpty() -> ScreenshotPreview(library, games, state)
                        else -> GalleryGrid(library, files, games, shots, trash, state) {
                            state.clearSelection()
                            state.error = null
                            state.changes = 0
                            trash = !trash
                        }
                    }
                }
            }
        }
    }
}

private fun gameChoices(games: List<ScreenshotGame>): List<Pair<String, String>> {
    val labels = games.map { game ->
        game.id to listOf(game.title, game.platform, game.edition).filter { it.isNotBlank() }.joinToString(" · ")
    }
    val counts = labels.groupingBy { it.second }.eachCount()
    return labels.map { (id, name) -> id to if (counts[name] == 1) name else "$name · ${id.take(8)}" }
}

@Composable
private fun ShotMenu(
    tag: String, prompt: StringResource, choices: List<Pair<String, String>>, current: String?,
    enabled: Boolean, select: (String?) -> Unit,
) {
    val label = stringResource(prompt)
    val entries = listOf(null to label) + choices
    val display = entries.firstOrNull { it.first == current }?.second ?: label
    StitchSelect(display, tag, entries.mapIndexed { index, (id, text) ->
        SelectOption(text, "$tag-$index", id == current)
    }, description = if (display == label) label else "$label · $display", enabled = enabled,
        shelfPill = !LocalShellCompact.current && tag in setOf("shotGame", "shotPlatform", "shotDate")) {
        select(entries[it].first)
    }
}

@Composable
private fun GalleryGrid(
    library: ScreenshotLibrary,
    files: BackupFiles,
    games: List<ScreenshotGame>,
    shots: List<Screenshot>,
    trash: Boolean,
    state: GalleryState,
    toggleTrash: () -> Unit,
) {
    val game = state.game
    val platform = state.platform
    val date = state.date
    val titles = remember(games) { games.associate { it.id to it.title } }
    val options = remember(games) { gameChoices(games) }
    val visible = remember(shots, game, platform, date) {
        shots.filter { (_, draft) ->
            (game == null || draft.gameId == game) &&
                (platform == null || draft.platform.orEmpty() == platform) &&
                (date == null || draft.capturedAt.orEmpty().take(10) == date)
        }
    }
    val pick = files as? ScreenshotPicker
    val free = !state.busy && state.action == null
    val selected = state.selection
    val undo = state.undo
    val compact = LocalShellCompact.current
    val columns = if (compact) { if (layoutFontScale > 1.45f) 1 else 2 } else 3
    LazyVerticalGrid(GridCells.Fixed(columns), Modifier.widthIn(max = 1024.dp).fillMaxSize().testTag("shotGrid"),
        contentPadding = PaddingValues(if (compact) 16.dp else 24.dp),
        horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp)) {
        val tools = !compact || state.showFilters || trash || selected.isNotEmpty() ||
            undo.isNotEmpty() || visible.isEmpty() || platform != null || date != null
        if (tools) item(span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(Gap)) {
                if (selected.isEmpty()) {
                    FlowRow(Modifier.fillMaxWidth().padding(bottom = if (compact) 0.dp else 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(4.dp),
                        itemVerticalAlignment = Alignment.CenterVertically) {
                        ImportTabs {
                            ImportTab(if (trash) stringResource(Res.string.shot_gallery)
                                else stringResource(Res.string.v2_shots_linked, visible.size),
                                "shotAssigned", !trash, free) { if (trash) toggleTrash() }
                            ImportTab(stringResource(Res.string.shot_trash), "shotTrash", trash, free) {
                                if (!trash) toggleTrash()
                            }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap),
                            verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                            if (shots.isNotEmpty()) {
                                val unknown = stringResource(Res.string.unknown_date)
                                val unspecified = stringResource(Res.string.shot_unknown_platform)
                                ShotMenu("shotGame", Res.string.shot_games, options, game, free) { state.game = it }
                                ShotMenu("shotPlatform", Res.string.shot_platforms, shots.map { it.draft.platform.orEmpty() }
                                    .distinct().sorted().map { it to it.ifBlank { unspecified } }, platform, free) { state.platform = it }
                                ShotMenu("shotDate", Res.string.shot_dates, shots.map { it.draft.capturedAt.orEmpty().take(10) }
                                    .distinct().sortedDescending().map { it to it.ifBlank { unknown } }, date, free) { state.date = it }
                            }
                            if (compact && !trash && games.isNotEmpty()) pick?.steamFolderPicker?.let { scan ->
                                SettingsAction(stringResource(Res.string.v2_shots_folder), "shotScan", enabled = free) {
                                    state.selectFiles(library, scan)
                                }
                            }
                            if (visible.isNotEmpty()) SettingsAction(stringResource(Res.string.manage_all),
                                "shotAll", Glyph.Check, enabled = free) {
                                state.selection = visible.map { it.id }.toSet()
                            }
                            if (!trash && undo.isNotEmpty()) StitchTextButton({
                                state.run {
                                    library.undo(undo)
                                    state.undo = emptySet()
                                    state.changes = undo.size
                                }
                            }, Modifier.testTag("shotUndo"), enabled = free) { Text(stringResource(Res.string.manage_undo)) }
                        }
                    }
                    if (!trash && games.isEmpty()) Text(stringResource(Res.string.shot_no_games))
                    if (!trash && games.isNotEmpty()) pick?.screenshotDrop?.Area(free) { state.selectFiles(library, it) }
                }
                if (visible.isEmpty()) Text(stringResource(Res.string.shot_empty))
                else if (selected.isNotEmpty()) GalleryActions(library, state, visible, options, trash)
            }
        }
        items(visible, key = { it.id }) { shot ->
            val draft = shot.draft
            val label = listOfNotNull(titles[draft.gameId] ?: draft.gameId.take(8), draft.platform,
                draft.capturedAt?.take(10) ?: stringResource(Res.string.unknown_date)).joinToString(" · ")
            val checked = shot.id in selected
            val colors = MaterialTheme.colorScheme
            StitchArtworkCard(Modifier.fillMaxWidth(),
                border = BorderStroke(1.dp, if (checked) colors.primary else colors.outlineVariant)) {
                if (!trash) {
                    ShotImage(shot.id, label, Modifier.fillMaxWidth().aspectRatio(16f / 9)
                        .testTag("shotOpen-${shot.id}").clickable(enabled = free) { state.detail = shot }, crop = true) {
                        library.thumbnail(shot.id, render = Artwork::previewBytes)?.thumbnail()
                    }
                }
                val gameTitle = titles[draft.gameId] ?: draft.gameId.take(8)
                val platformName = if (draft.source == "STEAM") "Steam" else draft.platform
                val subtitle = if (compact && game != null) platformName ?: gameTitle else gameTitle
                Column(Modifier.fillMaxWidth().testTag("shotCheck-" + shot.id)
                    .semantics { contentDescription = label }
                    .toggleable(checked, free, Role.Checkbox) {
                        state.selection = if (it) selected + shot.id else selected - shot.id
                    }.heightIn(min = if (compact) 44.dp else 48.dp).padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (selected.isNotEmpty() || trash) StitchCheckbox(checked, null, Modifier.size(18.dp), enabled = free)
                        else ArchivePlatformLogo(platformName.orEmpty(), Modifier.size(16.dp))
                        Text(subtitle, Modifier.weight(1f), style = if (compact) MaterialTheme.typography.labelSmall
                            else MaterialTheme.typography.labelMedium, maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        Text(draft.capturedAt?.take(10)?.takeLast(5) ?: "—", style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace, color = colors.onSurfaceVariant)
                    }
                    if (!compact) {
                        val caption = draft.description.ifBlank { draft.fileName }
                        Text(caption + " · " + shot.width + "×" + shot.height, maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun GalleryActions(
    library: ScreenshotLibrary, state: GalleryState, visible: List<Screenshot>,
    options: List<Pair<String, String>>, trash: Boolean,
) {
    val selected = state.selection
    val action = state.action
    val enabled = !state.busy
    var target by remember(action) { mutableStateOf<String?>(null) }
    if (action != null) {
        Text(stringResource(when (action) {
            ShotAction.Move -> Res.string.shot_move_note
            ShotAction.Remove -> Res.string.shot_remove_note
            ShotAction.Purge -> Res.string.shot_purge_note
        }, selected.size))
        if (action == ShotAction.Move) ShotMenu("shotTarget", Res.string.shot_assign, options, target, enabled) { target = it }
        Row {
            StitchTextButton({ state.action = null }, enabled = enabled) { Text(stringResource(Res.string.cancel_label)) }
            StitchButton({
                state.run {
                    when (action) {
                        ShotAction.Move -> {
                            val game = library.games.first().single { it.id == target }
                            library.reassign(selected, game.id, game.platform.ifBlank { null }, game.edition.ifBlank { null })
                        }
                        ShotAction.Remove -> { library.remove(selected); state.undo = selected }
                        ShotAction.Purge -> { library.purge(selected); state.undo = state.undo - selected }
                    }
                    state.changes = selected.size
                    state.clearSelection()
                }
            }, Modifier.testTag("shotConfirm"), enabled = enabled && (action != ShotAction.Move || target != null)) {
                Text(stringResource(Res.string.manage_confirm))
            }
        }
    } else FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
        if (selected.size < visible.size) StitchTextButton({ state.selection = visible.map { it.id }.toSet() },
            Modifier.testTag("shotAll"), enabled = enabled) {
            Text(stringResource(Res.string.manage_all))
        }
        if (selected.isNotEmpty()) {
            StitchTextButton({ state.clearSelection() }, enabled = enabled) { Text(stringResource(Res.string.manage_clear)) }
            if (trash) StitchTextButton({
                state.run {
                    library.undo(selected)
                    state.undo = state.undo - selected
                    state.changes = selected.size
                    state.clearSelection()
                }
            }, enabled = enabled) { Text(stringResource(Res.string.manage_restore)) }
            else StitchTextButton({ state.action = ShotAction.Move }, enabled = enabled) { Text(stringResource(Res.string.shot_move)) }
            StitchTextButton({ state.action = if (trash) ShotAction.Purge else ShotAction.Remove },
                Modifier.testTag("shotRemove"), enabled = enabled) {
                Text(stringResource(if (trash) Res.string.shot_purge else Res.string.manage_move),
                    color = MaterialTheme.colorScheme.error)
            }
        }
        Text(stringResource(Res.string.manage_count, selected.size, visible.size),
            Modifier.align(Alignment.CenterVertically).semantics { liveRegion = LiveRegionMode.Polite })
    }
}

@Composable
private fun ScreenshotPreview(library: ScreenshotLibrary, games: List<ScreenshotGame>, state: GalleryState) {
    val hashes = remember { mutableMapOf<ScreenshotFile, String>() }
    val choices = state.preview
    val options = remember(games) { gameChoices(games) }
    val ready = remember(choices) { choices.filter { it.checked && it.game != null } }
    val pending = remember(choices) { choices.count { it.game == null } }
    var filter by remember { mutableIntStateOf(0) }
    val visible = remember(choices, filter) { choices.filter {
        when (filter) { 1 -> it.game != null; 2 -> it.game == null; else -> true }
    } }
    val enabled = !state.busy
    fun replace(row: ScreenshotChoice, next: ScreenshotChoice) {
        state.preview = state.preview.map { if (it.file === row.file) next else it }
    }
    LazyVerticalGrid(GridCells.Adaptive(230.dp), Modifier.fillMaxSize().testTag("shotPreview"),
        contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(Gap)) {
                ImportTabs {
                    listOf(Res.string.v2_shots_all to choices.size, Res.string.v2_shots_linked to choices.size - pending,
                        Res.string.v2_shots_pending to pending).forEachIndexed { index, (label, count) ->
                        ImportTab(stringResource(label, count), "shotPreviewTab-$index", filter == index, enabled) {
                            filter = index
                        }
                    }
                }
                Text(stringResource(Res.string.shot_help, pending))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap), verticalArrangement = Arrangement.spacedBy(Gap)) {
                    if (pending > 0 && filter != 1) ShotMenu("shotPending", Res.string.shot_pending, options, null, enabled) { id ->
                        val game = games.singleOrNull { it.id == id } ?: return@ShotMenu
                        state.preview = choices.map { if (it.game == null && it.checked) it.copy(game = game) else it }
                    }
                    val all = visible.all { it.checked }
                    StitchTextButton({
                        val included = visible.mapTo(mutableSetOf()) { it.file }
                        state.preview = choices.map { if (it.file in included) it.copy(checked = !all) else it }
                    }, enabled = enabled && visible.isNotEmpty()) {
                        Text(stringResource(if (all) Res.string.manage_clear else Res.string.manage_all))
                    }
                    StitchTextButton({ state.preview = emptyList() }, Modifier.testTag("shotSkip"), enabled = enabled) {
                        Text(stringResource(Res.string.server_skip_all))
                    }
                    StitchButton({
                        state.run {
                            val fresh = library.games.first()
                            val failed = mutableSetOf<ScreenshotFile>()
                            val completed = mutableSetOf<ScreenshotFile>()
                            val reviewed = hashes.toMap()
                            for (row in ready) {
                                try {
                                    shotReads.withPermit {
                                        saveScreenshotChoice(library, row, fresh, reviewed[row.file])
                                    }
                                    completed.add(row.file)
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    failed.add(row.file)
                                }
                                state.progress++
                            }
                            state.changes = completed.size
                            state.preview = choices.filter { it.file !in completed }.map { row ->
                                if (row.file in failed) row.copy(failed = true, checked = false)
                                else row
                            }
                            if (failed.isNotEmpty()) state.error = Res.string.shot_import_failed
                        }
                    }, Modifier.testTag("shotImport"), enabled = enabled && ready.isNotEmpty() && filter != 2) {
                        Text(stringResource(Res.string.shot_import, ready.size))
                    }
                }
            }
        }
        if (visible.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            Text(stringResource(Res.string.shot_empty))
        }
        items(visible) { row ->
            val file = row.file
            StitchArtworkCard(Modifier.fillMaxWidth()) {
                ShotImage(file to row.failed, file.name, Modifier.fillMaxWidth().aspectRatio(16f / 9)) {
                    val bytes = file.read()
                    val (image, hash) = withContext(Dispatchers.Default) {
                        inspectArtwork(bytes).thumbnail() to bytes.toByteString().sha256().hex()
                    }
                    hashes[file] = hash
                    image
                }
                ShotCheck(file.name, row.checked, enabled, "shotInclude") {
                    replace(row, row.copy(checked = it))
                }
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(Gap)) {
                    Text(listOfNotNull(file.steamAppId?.let { "Steam · $it" },
                        row.capturedAt ?: stringResource(Res.string.unknown_date)).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall)
                    if (row.failed) Text(stringResource(Res.string.shot_failed), color = MaterialTheme.colorScheme.error)
                    ShotMenu("shotAssign", Res.string.shot_assign, options, row.game?.id, enabled) { id ->
                        replace(row, row.copy(game = games.singleOrNull { it.id == id }, automatic = false))
                    }
                }
            }
        }
    }
}

@Composable
private fun ShotCheck(label: String, checked: Boolean, enabled: Boolean, tag: String, toggle: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().testTag(tag).toggleable(checked, enabled, Role.Checkbox, onValueChange = toggle)
        .heightIn(min = 48.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Gap)) {
        StitchCheckbox(checked, null, enabled = enabled)
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}

// Limit both file reads and decoding. Each grid cell retains only its own visible thumbnail.
private val shotReads = Semaphore(2)

@Composable
internal fun ShotImage(key: Any, label: String, modifier: Modifier, crop: Boolean = false, load: suspend () -> ImageBitmap?) = key(key) {
    var attempt by remember { mutableIntStateOf(0) }
    val bitmap by produceState<Result<ImageBitmap>?>(null, attempt) {
        value = null
        try {
            value = Result.success(checkNotNull(shotReads.withPermit { load() }))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            value = Result.failure(failure)
        }
    }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerLow), contentAlignment = Alignment.Center) {
        val image = bitmap?.getOrNull()
        when {
            image != null -> Image(image, label, Modifier.fillMaxSize(), contentScale = if (crop) ContentScale.Crop else ContentScale.Fit)
            bitmap == null -> BusySpinner(Modifier.size(24.dp))
            else -> StitchTextButton({ attempt++ }) { Text(stringResource(Res.string.shot_unreadable)) }
        }
    }
}

@Composable
private fun ScreenshotDetail(library: ScreenshotLibrary, files: BackupFiles, shot: Screenshot, state: GalleryState) {
    var description by remember(shot) { mutableStateOf(shot.draft.description) }
    var expanded by remember { mutableStateOf(false) }
    val enabled = !state.busy
    Column(Modifier.fillMaxSize()) {
        val expand = stringResource(if (expanded) Res.string.shot_details else Res.string.shot_expand)
        ShotImage(shot.id, shot.draft.fileName, Modifier.weight(1f).fillMaxWidth()
            .clickable(onClickLabel = expand) { expanded = !expanded }) {
            val original = checkNotNull(library.read(shot.id))
            withContext(Dispatchers.Default) { CoverDecoder().decode(inspectArtwork(original)) }
        }
        if (!expanded) Column(Modifier.fillMaxWidth().fillMaxHeight(.55f).verticalScroll(rememberScrollState())
            .padding(16.dp), verticalArrangement = Arrangement.spacedBy(Gap)) {
            Text(listOfNotNull(shot.draft.platform, shot.draft.edition, shot.draft.capturedAt,
                "${shot.width} × ${shot.height}").joinToString(" · "))
            StitchTextField(description, { description = it }, Modifier.fillMaxWidth().testTag("shotDescription"),
                label = { Text(stringResource(Res.string.shot_description)) }, enabled = enabled, maxLines = 3)
            Text(stringResource(Res.string.shot_warning), style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                StitchButton({
                    state.run {
                        library.describe(shot.id, description)
                        state.detail = null
                        state.changes = 1
                    }
                }, Modifier.testTag("shotSave"), enabled = enabled && description != shot.draft.description) {
                    Text(stringResource(Res.string.save_local))
                }
                StitchTextButton({ state.run { files.saveImage(checkNotNull(library.read(shot.id))) } }, enabled = enabled) {
                    Text(stringResource(Res.string.original_export))
                }
                if (files is ScreenshotShare) StitchTextButton({
                    state.run { files.shareScreenshot(checkNotNull(library.read(shot.id))) }
                }, enabled = enabled) { Text(stringResource(Res.string.shot_share)) }
            }
        }
    }
}
