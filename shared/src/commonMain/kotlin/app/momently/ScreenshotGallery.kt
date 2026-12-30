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
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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
    dismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val state = remember(library, initialGameId) { GalleryState(scope, initialGameId) }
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
    Dialog(onDismissRequest = ::back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val full = LocalShellCompact.current || detail != null
        val frame = if (full) Modifier else Modifier.padding(24.dp).widthIn(max = 1080.dp).heightIn(max = 800.dp)
        Surface(frame.fillMaxSize().safeDrawingPadding().imePadding().testTag("shotGallery"),
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
            shape = if (full) androidx.compose.ui.graphics.RectangleShape else PanelShape) {
            Column {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    val title = when {
                        detail != null -> detail.draft.fileName
                        state.preview.isNotEmpty() -> stringResource(Res.string.shot_preview)
                        trash -> stringResource(Res.string.shot_trash)
                        else -> stringResource(Res.string.shot_gallery)
                    }
                    Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge,
                        maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    val close = detail == null && state.preview.isEmpty() && state.selection.isEmpty()
                    TextButton(::back, Modifier.testTag("shotBack"), enabled = !state.busy) {
                        Text(stringResource(if (close) Res.string.metadata_close else Res.string.server_up))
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
                    TextButton({ refresh++ }) { Text(stringResource(Res.string.library_retry)) }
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

private val ScreenshotGame.label: String get() =
    listOf(title, platform, edition, id.take(8)).filter { it.isNotBlank() }.joinToString(" · ")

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
    }, description = if (display == label) label else "$label · $display", enabled = enabled) { select(entries[it].first) }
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
    val options = remember(games) { games.map { it.id to it.label } }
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
    fun selectFiles(read: suspend () -> List<ScreenshotFile>?) = state.run {
        val batch = read() ?: return@run
        if (batch.isEmpty()) state.error = Res.string.shot_no_files
        else state.preview = screenshotChoices(batch, library.games.first(), game)
    }
    LazyVerticalGrid(GridCells.Adaptive(208.dp), Modifier.fillMaxSize().testTag("shotGrid"),
        contentPadding = PaddingValues(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(Gap)) {
                if (selected.isEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                        if (!trash && pick != null) Button({ selectFiles(pick::pickScreenshots) },
                            Modifier.testTag("shotPick"), enabled = free && games.isNotEmpty()) {
                            Text(stringResource(Res.string.shot_pick))
                        }
                        OutlinedButton(toggleTrash, Modifier.testTag("shotTrash"), enabled = free) {
                            Text(stringResource(if (trash) Res.string.shot_gallery else Res.string.shot_trash))
                        }
                        if (!trash && undo.isNotEmpty()) TextButton({
                            state.run {
                                library.undo(undo)
                                state.undo = emptySet()
                                state.changes = undo.size
                            }
                        }, Modifier.testTag("shotUndo"), enabled = free) { Text(stringResource(Res.string.manage_undo)) }
                    }
                    if (!trash && games.isEmpty()) Text(stringResource(Res.string.shot_no_games))
                    if (!trash && games.isNotEmpty()) pick?.screenshotDrop?.Area(free) { selectFiles(it) }
                }
                if (shots.isNotEmpty() && selected.isEmpty()) {
                    val unknown = stringResource(Res.string.unknown_date)
                    val unspecified = stringResource(Res.string.shot_unknown_platform)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap), verticalArrangement = Arrangement.spacedBy(Gap)) {
                        ShotMenu("shotGame", Res.string.shot_games, options, game, free) { state.game = it }
                        ShotMenu("shotPlatform", Res.string.shot_platforms, shots.map { it.draft.platform.orEmpty() }
                            .distinct().sorted().map { it to it.ifBlank { unspecified } }, platform, free) { state.platform = it }
                        ShotMenu("shotDate", Res.string.shot_dates, shots.map { it.draft.capturedAt.orEmpty().take(10) }
                            .distinct().sortedDescending().map { it to it.ifBlank { unknown } }, date, free) { state.date = it }
                    }
                }
                if (visible.isEmpty()) Text(stringResource(Res.string.shot_empty))
                else GalleryActions(library, state, visible, options, trash)
            }
        }
        items(visible, key = { it.id }) { shot ->
            val draft = shot.draft
            val label = listOfNotNull(titles[draft.gameId] ?: draft.gameId.take(8), draft.platform,
                draft.capturedAt?.take(10) ?: stringResource(Res.string.unknown_date)).joinToString(" · ")
            OutlinedCard(Modifier.fillMaxWidth(), shape = PanelShape) {
                if (!trash) {
                    ShotImage(shot.id, label, Modifier.fillMaxWidth().aspectRatio(16f / 9)
                        .testTag("shotOpen-${shot.id}").clickable(enabled = free) { state.detail = shot }) {
                        library.thumbnail(shot.id, render = Artwork::previewBytes)?.thumbnail()
                    }
                }
                ShotCheck(label, shot.id in selected, free, "shotCheck-${shot.id}") {
                    state.selection = if (it) selected + shot.id else selected - shot.id
                }
                val caption = draft.description.ifBlank { draft.fileName }
                Text(caption, Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp), maxLines = 2,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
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
            TextButton({ state.action = null }, enabled = enabled) { Text(stringResource(Res.string.cancel_label)) }
            Button({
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
        TextButton({ state.selection = visible.map { it.id }.toSet() }, Modifier.testTag("shotAll"), enabled = enabled) {
            Text(stringResource(Res.string.manage_all))
        }
        if (selected.isNotEmpty()) {
            TextButton({ state.clearSelection() }, enabled = enabled) { Text(stringResource(Res.string.manage_clear)) }
            if (trash) TextButton({
                state.run {
                    library.undo(selected)
                    state.undo = state.undo - selected
                    state.changes = selected.size
                    state.clearSelection()
                }
            }, enabled = enabled) { Text(stringResource(Res.string.manage_restore)) }
            else TextButton({ state.action = ShotAction.Move }, enabled = enabled) { Text(stringResource(Res.string.shot_move)) }
            TextButton({ state.action = if (trash) ShotAction.Purge else ShotAction.Remove },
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
    val options = remember(games) { games.map { it.id to it.label } }
    val ready = remember(choices) { choices.filter { it.checked && it.game != null } }
    val pending = remember(choices) { choices.count { it.game == null } }
    val enabled = !state.busy
    fun replace(row: ScreenshotChoice, next: ScreenshotChoice) {
        state.preview = state.preview.map { if (it.file === row.file) next else it }
    }
    LazyVerticalGrid(GridCells.Adaptive(230.dp), Modifier.fillMaxSize().testTag("shotPreview"),
        contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(Gap)) {
                Text(stringResource(Res.string.shot_help, pending))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap), verticalArrangement = Arrangement.spacedBy(Gap)) {
                    if (pending > 0) ShotMenu("shotPending", Res.string.shot_pending, options, null, enabled) { id ->
                        val game = games.singleOrNull { it.id == id } ?: return@ShotMenu
                        state.preview = choices.map { if (it.game == null && it.checked) it.copy(game = game) else it }
                    }
                    val all = choices.all { it.checked }
                    TextButton({ state.preview = choices.map { it.copy(checked = !all) } }, enabled = enabled) {
                        Text(stringResource(if (all) Res.string.manage_clear else Res.string.manage_all))
                    }
                    TextButton({ state.preview = emptyList() }, Modifier.testTag("shotSkip"), enabled = enabled) {
                        Text(stringResource(Res.string.server_skip_all))
                    }
                    Button({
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
                    }, Modifier.testTag("shotImport"), enabled = enabled && ready.isNotEmpty()) {
                        Text(stringResource(Res.string.shot_import, ready.size))
                    }
                }
            }
        }
        items(choices) { row ->
            val file = row.file
            OutlinedCard(Modifier.fillMaxWidth(), shape = PanelShape) {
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
        Checkbox(checked, null, enabled = enabled)
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}

// Limit both file reads and decoding. Each grid cell retains only its own visible thumbnail.
private val shotReads = Semaphore(2)

@Composable
private fun ShotImage(key: Any, label: String, modifier: Modifier, load: suspend () -> ImageBitmap?) = key(key) {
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
            image != null -> Image(image, label, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            bitmap == null -> BusySpinner(Modifier.size(24.dp))
            else -> TextButton({ attempt++ }) { Text(stringResource(Res.string.shot_unreadable)) }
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
            OutlinedTextField(description, { description = it }, Modifier.fillMaxWidth().testTag("shotDescription"),
                label = { Text(stringResource(Res.string.shot_description)) }, enabled = enabled, maxLines = 3)
            Text(stringResource(Res.string.shot_warning), style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                Button({
                    state.run {
                        library.describe(shot.id, description)
                        state.detail = null
                        state.changes = 1
                    }
                }, Modifier.testTag("shotSave"), enabled = enabled && description != shot.draft.description) {
                    Text(stringResource(Res.string.save_local))
                }
                TextButton({ state.run { files.saveImage(checkNotNull(library.read(shot.id))) } }, enabled = enabled) {
                    Text(stringResource(Res.string.original_export))
                }
                if (files is ScreenshotShare) TextButton({
                    state.run { files.shareScreenshot(checkNotNull(library.read(shot.id))) }
                }, enabled = enabled) { Text(stringResource(Res.string.shot_share)) }
            }
        }
    }
}
