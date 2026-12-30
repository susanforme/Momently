package app.momently

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.input.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

internal interface StoreFolderPicker {
    suspend fun pickFolder(store: GameStore, read: suspend (String) -> StoreBatch): StoreBatch?
}

internal val GameStore.label get() = if (this == GameStore.STEAM) "Steam" else "Epic Games"
internal fun Game.storeLabels() = holdings.map { it.item.store.label }.distinct().joinToString(" / ")

internal class GameImportAction(val hasSavedAccount: Boolean, val launch: () -> Unit)

// Own the open sheet above both placements so resizing the library preserves the preview.
@Composable
internal fun rememberGameImportAction(library: GameLibrary, open: (String) -> Unit): GameImportAction? {
    val sources = LocalSources.current
    val service = sources.service as? PlatformLibrary ?: return null
    var show by remember { mutableStateOf(false) }
    var saved by remember(service) { mutableStateOf<String?>(null) }
    LaunchedEffect(service) {
        try { saved = service.steamAccount() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* One-time entry and local files still work. */ }
    }
    if (show) StoreSheet(service, sources.files, library, saved, { saved = it }, { show = false }) {
        show = false
        open(it)
    }
    return GameImportAction(saved != null) { show = true }
}

@Composable
internal fun StoreEntry(library: GameLibrary, open: (String) -> Unit) {
    val action = rememberGameImportAction(library, open) ?: return
    Button(action.launch, Modifier.fillMaxWidth().testTag("storeEntry")) {
        Text(stringResource(if (action.hasSavedAccount) Res.string.store_check else Res.string.store_entry))
    }
    Text(stringResource(Res.string.store_help), style = MaterialTheme.typography.labelMedium)
    HorizontalDivider()
}

private data class Preview(val rows: List<StorePreview>, val skipped: Int)

@Composable
private fun StoreSheet(
    service: PlatformLibrary, files: BackupFiles, library: GameLibrary, saved: String?,
    rememberId: (String?) -> Unit, close: () -> Unit, open: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var store by remember { mutableStateOf(GameStore.STEAM) }
    var steamId by remember { mutableStateOf(saved.orEmpty()) }
    var epicLabel by remember { mutableStateOf("") }
    val secret = remember { TextFieldState() }
    LaunchedEffect(saved) { if (steamId.isEmpty() && saved != null) steamId = saved }
    DisposableEffect(secret) { onDispose { secret.clearText() } }
    var keep by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var committing by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<StringResource?>(null) }
    var review by remember { mutableStateOf<Preview?>(null) }
    var result by remember { mutableStateOf<List<String>?>(null) }
    var removing by remember { mutableStateOf(false) }
    val handler = LocalUriHandler.current
    val account = if (store == GameStore.STEAM) steamId.trim() else epicLabel.trim()
    val steam = store == GameStore.STEAM

    fun action(work: suspend () -> Unit) {
        if (busy) return
        busy = true
        failure = null
        scope.launch {
            try { work() }
            catch (e: CancellationException) { throw e }
            catch (_: StoreCredentialException) { failure = Res.string.store_secure }
            catch (_: StoreHiddenException) { failure = Res.string.store_private }
            catch (_: ProviderBusyException) { failure = Res.string.metadata_busy }
            catch (_: ProviderAccessException) { failure = Res.string.store_auth }
            catch (_: ImportChangedException) { review = null; failure = Res.string.store_stale }
            catch (_: Exception) { failure = if (committing) Res.string.store_error else Res.string.store_failed }
            finally { committing = false; busy = false }
        }
    }
    suspend fun preview(batch: StoreBatch?) {
        batch ?: return
        secret.clearText()
        keep = false
        val rows = library.previewStoreGames(batch.games)
        review = Preview(rows, batch.skipped + batch.games.size - rows.size)
    }
    suspend fun read(text: String) = service.readStoreFile(store, account, text)
    val accountFocus = remember { FocusRequester() }
    fun openEpic(folder: Boolean) = action {
        val alias = epicLabel.trim()
        val batch = if (folder && files is StoreFolderPicker) {
            files.pickFolder(GameStore.EPIC) { service.readStoreFile(GameStore.EPIC, alias, it) }
        } else files.open()?.let { service.readStoreFile(GameStore.EPIC, alias, it) }
        if (batch != null) {
            preview(batch)
            store = GameStore.EPIC
        }
    }
    fun back() {
        if (committing) return
        if (review != null && !busy) { review = null; failure = null } else close()
    }
    var manual by remember { mutableStateOf(false) }
    if (manual) {
        val games by library.games.collectAsState(emptyList())
        GameEditor(library, null, games, created = open, dismiss = { manual = false })
        return
    }
    Dialog(::back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val compact = LocalShellCompact.current
        Surface(Modifier.safeDrawingPadding().imePadding().padding(if (compact) 0.dp else 20.dp).widthIn(max = 1024.dp)
            .heightIn(max = 860.dp).fillMaxSize().testTag("storeSheet"),
            shape = if (compact) androidx.compose.ui.graphics.RectangleShape else PanelShape,
            color = MaterialTheme.colorScheme.surfaceContainerLowest) {
            Column {
                SettingsDetailHeader(
                    stringResource(Res.string.v2_game_import),
                    stringResource(if (review != null && !busy) Res.string.server_up else Res.string.metadata_close),
                    ::back, Modifier.testTag("storeBack"), enabled = !committing,
                    action = if (compact || review != null || result != null) null else ({
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SettingsAction(stringResource(Res.string.store_legendary),
                                "storeLegendary", Glyph.Download, enabled = !busy) {
                                openEpic(false)
                            }
                            SettingsAction(stringResource(Res.string.add_hand), "storeManual", Glyph.Edit, enabled = !busy) {
                                secret.clearText()
                                keep = false
                                manual = true
                            }
                        }
                    }),
                )
                StoreBody(compact, review != null) { scrollReview ->
                    if (busy) BusyBar(Modifier.fillMaxWidth())
                    failure?.let { Text(stringResource(it), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    val plan = review
                    val ids = result
                    if (!compact && !scrollReview && plan != null) {
                        StoreChoices(store, saved != null, !busy, files is StoreFolderPicker, plan.rows.size) { option ->
                            back()
                            store = option
                        }
                    }
                    when {
                        ids != null -> {
                            Text(stringResource(Res.string.store_saved_count, ids.size),
                                Modifier.testTag("storeSaved").semantics { liveRegion = LiveRegionMode.Polite })
                            Button({ open(ids.first()) }, Modifier.testTag("storeOpen"), enabled = !committing) { Text(stringResource(Res.string.store_open)) }
                            if (steam) StoreEnrichment(library, ids) { committing = it }
                        }
                        plan != null -> StoreReview(plan, scrollReview, !busy, ::back) { rows ->
                            committing = true
                            action {
                                result = library.confirmStoreGames(rows)
                                review = null
                            }
                        }
                        else -> Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(if (compact) 16.dp else 24.dp)) {
                            StoreChoices(store, saved == steamId.trim() && secret.text.isBlank(),
                                !busy, files is StoreFolderPicker, shortcut = { option ->
                                if (option == GameStore.EPIC) openEpic(files is StoreFolderPicker)
                                else if (saved != null && steamId.trim() == saved && secret.text.isBlank()) {
                                    action {
                                        preview(service.steamGames(saved, "", false))
                                        store = GameStore.STEAM
                                    }
                                } else {
                                    store = GameStore.STEAM
                                    accountFocus.requestFocus()
                                }
                            }) {
                                keep = false
                                store = it
                                failure = null
                                secret.clearText()
                            }
                            SettingsPanel(Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(if (compact) 14.dp else 16.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text(stringResource(if (steam) Res.string.store_steam else Res.string.store_epic),
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    OutlinedTextField(if (steam) steamId else epicLabel, {
                                        if (steam) {
                                            if (it != steamId) { keep = false; secret.clearText() }
                                            steamId = it.take(150)
                                        } else epicLabel = it.take(64)
                                    }, Modifier.fillMaxWidth().focusRequester(accountFocus).testTag("storeAccount"), enabled = !busy, singleLine = true,
                                        shape = PanelShape, colors = OutlinedTextFieldDefaults.colors(
                                            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                                        label = { Text(stringResource(if (steam) Res.string.store_id else Res.string.store_alias)) })
                                    if (steam) {
                                        val label = stringResource(Res.string.store_key)
                                        val bound = saved == account
                                        Text(stringResource(if (bound) Res.string.store_saved else Res.string.store_key),
                                            style = MaterialTheme.typography.labelLarge)
                                        BasicSecureTextField(state = secret, enabled = !busy, textObfuscationMode = TextObfuscationMode.Hidden,
                                            modifier = Modifier.fillMaxWidth().testTag("storeSecret").semantics { contentDescription = label }
                                                .background(MaterialTheme.colorScheme.surfaceContainerLow, PanelShape)
                                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, PanelShape).padding(14.dp),
                                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface))
                                        FlowRow {
                                            TextButton({
                                                try { handler.openUri("https://steamcommunity.com/dev/apikey") }
                                                catch (_: Exception) { failure = Res.string.metadata_browse_failed }
                                            }) { Text(stringResource(Res.string.store_key_link)) }
                                            if (saved != null) TextButton({ removing = true }, enabled = !busy) {
                                                Text(stringResource(Res.string.store_forget))
                                            }
                                        }
                                        if (secret.text.isNotBlank()) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                            .toggleable(keep, !busy, Role.Checkbox) { keep = it }, verticalAlignment = Alignment.CenterVertically) {
                                            Checkbox(keep, null)
                                            Text(stringResource(Res.string.store_save))
                                        }
                                        Button({ action {
                                            val key = secret.text.toString().trim()
                                            val batch = service.steamGames(account, key, keep)
                                            if (keep && key.isNotBlank()) {
                                                val id = service.steamAccount()
                                                rememberId(id)
                                                steamId = id.orEmpty()
                                            }
                                            preview(batch)
                                        } }, Modifier.testTag("storeLoad").then(if (compact) Modifier.fillMaxWidth() else Modifier), shape = PanelShape,
                                            enabled = !busy && account.isNotBlank() && (bound || secret.text.isNotBlank())) {
                                            Text(stringResource(if (bound) Res.string.store_check else Res.string.store_load))
                                        }
                                    }
                                    Text(stringResource(if (files is StoreFolderPicker) Res.string.store_desktop_files
                                        else Res.string.store_mobile_files), style = MaterialTheme.typography.bodySmall)
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        if (compact || steam) SettingsAction(stringResource(Res.string.store_file),
                                            "storeFile", Glyph.Download, enabled = !busy) {
                                            action { files.open()?.let { preview(read(it)) } }
                                        }
                                        if (files is StoreFolderPicker) SettingsAction(stringResource(Res.string.store_folder),
                                            "storeFolder", Glyph.Search, enabled = !busy) {
                                            action { preview(files.pickFolder(store, ::read)) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (removing) AlertDialog(onDismissRequest = { removing = false },
            text = { Text(stringResource(Res.string.store_forget_help)) },
            confirmButton = { TextButton({
                removing = false
                action { service.forgetSteam(); rememberId(null); secret.clearText(); keep = false }
            }) { Text(stringResource(Res.string.store_forget)) } },
            dismissButton = { TextButton({ removing = false }) { Text(stringResource(Res.string.server_up)) } })
    }
}

@Composable
private fun ColumnScope.StoreBody(
    compact: Boolean, reviewing: Boolean, content: @Composable ColumnScope.(Boolean) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
        // Keep the list usable when the keyboard or a short window crowds out the fixed controls.
        val scrollReview = reviewing && maxHeight < (if (compact) 460.dp else 560.dp) * layoutFontScale
        val scroll = rememberScrollState()
        LaunchedEffect(reviewing) { scroll.scrollTo(0) }
        Column(Modifier.fillMaxSize().then(if (scrollReview) Modifier.verticalScroll(scroll) else Modifier)
            .padding(if (compact) 16.dp else 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            content(scrollReview)
        }
    }
}

@Composable
private fun StoreChoices(
    selected: GameStore, saved: Boolean, idle: Boolean, folders: Boolean, count: Int? = null,
    shortcut: ((GameStore) -> Unit)? = null, choose: (GameStore) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val compact = LocalShellCompact.current
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        GameStore.entries.forEach { option ->
            val current = option == selected
            Surface(Modifier.weight(1f).fillMaxHeight().testTag("store" + option.name)
                .selectable(current, enabled = idle, role = Role.RadioButton) { if (!current) choose(option) },
                shape = PanelShape, color = colors.surfaceContainerLowest,
                border = BorderStroke(1.dp, if (current) colors.primary else colors.outlineVariant)) {
                Column(Modifier.padding(if (compact) 10.dp else 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!compact) Box(Modifier.size(36.dp).background(colors.surfaceContainerLow, PanelShape),
                            contentAlignment = Alignment.Center) { ArchivePlatformLogo(option.label) }
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (compact) {
                                    ArchivePlatformLogo(option.label, Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                }
                                Text(option.label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                                if (current) StitchIcon(Glyph.Check, Modifier.size(16.dp))
                            }
                            Text(stringResource(when {
                                option == GameStore.EPIC && folders -> Res.string.store_epic_folder
                                option == GameStore.EPIC -> Res.string.v2_game_epic
                                saved -> Res.string.v2_game_prepared
                                else -> Res.string.v2_game_account
                            }), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        }
                    }
                    if (!compact && shortcut != null) {
                        val steam = option == GameStore.STEAM
                        HorizontalDivider()
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                            itemVerticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(when {
                                !steam && folders -> Res.string.import_installed
                                !steam -> Res.string.v2_game_local
                                saved -> Res.string.import_saved
                                else -> Res.string.import_needs_key
                            }), Modifier.weight(1f).widthIn(min = 90.dp), style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace, color = colors.onSurfaceVariant)
                            SettingsAction(stringResource(when {
                                steam && saved -> Res.string.store_check
                                steam -> Res.string.home_provider_configure
                                folders -> Res.string.store_folder
                                else -> Res.string.store_legendary
                            }), "storeShortcut-" + option.name, if (steam) Glyph.Refresh else Glyph.Download,
                                filled = steam, enabled = idle) { shortcut(option) }
                        }
                    }
                    if (current && count != null) {
                        HorizontalDivider()
                        Text(stringResource(Res.string.v2_game_rows, count), style = MaterialTheme.typography.labelMedium,
                            fontFamily = FontFamily.Monospace, color = colors.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.StoreReview(
    plan: Preview, scrollReview: Boolean, idle: Boolean, skip: () -> Unit, confirm: (List<StorePreview>) -> Unit,
) {
    val defaults = remember(plan) { plan.rows.filter { it.selectedByDefault }.toSet() }
    var selected by remember(plan) { mutableStateOf(defaults) }
    var term by remember(plan) { mutableStateOf("") }
    var filter by remember(plan) { mutableStateOf<StoreAction?>(null) }
    val counts = remember(plan) { plan.rows.groupingBy { it.action }.eachCount() }
    val visible = remember(plan, term, filter) { plan.rows.filter {
        (filter == null || it.action == filter) && (it.item.title.contains(term, true) ||
            it.item.externalId.contains(term, true) || it.localTitle?.contains(term, true) == true)
    } }
    if (plan.rows.isEmpty()) { Text(stringResource(Res.string.store_empty)); return }
    val colors = MaterialTheme.colorScheme
    val compact = LocalShellCompact.current
    val options = listOf(null to Res.string.filter_all, StoreAction.ADD to Res.string.store_add,
        StoreAction.UPDATE to Res.string.store_update, StoreAction.REVIEW to Res.string.v2_game_check,
        StoreAction.UNCHANGED to Res.string.store_same, StoreAction.TRASHED to Res.string.store_trash)
    Column(if (scrollReview) Modifier else Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ImportTabs {
            for ((type, label) in options) {
                val count = if (type == null) plan.rows.size else counts[type] ?: 0
                if (count == 0) continue
                ImportTab(stringResource(label) + " ($count)", "storeFilter-" + (type?.name ?: "ALL"),
                    filter == type, idle) { filter = type }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(term, { term = it.trimStart() }, Modifier.weight(1f).testTag("storeFilterTerm"),
                singleLine = true, label = { Text(stringResource(Res.string.store_search)) })
            if (!compact) {
                TextButton({ selected = defaults }, enabled = idle) { Text(stringResource(Res.string.store_select)) }
                TextButton({ selected = emptySet() }, enabled = idle) { Text(stringResource(Res.string.selection_clear)) }
            }
        }
        if (compact) FlowRow {
            TextButton({ selected = defaults }, enabled = idle) { Text(stringResource(Res.string.store_select)) }
            TextButton({ selected = emptySet() }, enabled = idle) { Text(stringResource(Res.string.selection_clear)) }
        }
        if (plan.skipped > 0) Text(stringResource(Res.string.store_summary, counts[StoreAction.ADD] ?: 0,
            counts[StoreAction.UPDATE] ?: 0, counts[StoreAction.UNCHANGED] ?: 0, counts[StoreAction.REVIEW] ?: 0,
            plan.skipped + (counts[StoreAction.TRASHED] ?: 0)), style = MaterialTheme.typography.bodySmall)
        val listSize = if (scrollReview) Modifier.height(256.dp) else Modifier.weight(1f)
        LazyColumn(listSize.fillMaxWidth().testTag("storeRows")
            .clip(PanelShape).border(1.dp, colors.outlineVariant, PanelShape)) {
            if (visible.isEmpty()) item { Text(stringResource(Res.string.shelf_no_results), Modifier.padding(16.dp)) }
            items(visible, key = { it.item.externalId }) { row ->
                val checked = row in selected
                Row(Modifier.fillMaxWidth().testTag("storeRow-" + row.item.externalId)
                    .toggleable(checked, idle && row.canConfirm, Role.Checkbox) {
                        selected = if (it) selected + row else selected - row
                    }.heightIn(min = 60.dp).padding(if (compact) 8.dp else 12.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Checkbox(checked, null, enabled = idle && row.canConfirm)
                    if (!compact) {
                        val frame = Modifier.size(44.dp, 64.dp).clip(MaterialTheme.shapes.small)
                        val id = row.gameId
                        if (id != null) MediaArtwork(MediaRef(MediaKind.GAME, id), row.item.title, frame)
                        else ArtworkFallback(MediaKind.GAME, row.item.title, frame)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(listOfNotNull(row.localTitle, row.item.title).distinct().joinToString(" / "),
                            style = MaterialTheme.typography.titleMedium)
                        val before = row.previousMinutes ?: row.manualMinutes.takeIf { it > 0 }
                        val after = row.item.minutes ?: row.previousMinutes
                        val amount = if (before != null && before != after) {
                            mediaDuration(before, DurationStyle.Exact) + " → " + mediaDuration(after, DurationStyle.Exact)
                        } else mediaDuration(after)
                        Row(verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ArchivePlatformLogo(row.item.store.label, Modifier.size(16.dp))
                            val identity = if (row.item.store == GameStore.STEAM) "AppID " + row.item.externalId
                                else row.item.externalId
                            Text(identity, Modifier.background(colors.surfaceContainerLow, MaterialTheme.shapes.small)
                                .padding(horizontal = 6.dp, vertical = 2.dp), maxLines = 2,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall,
                                color = colors.onSurfaceVariant)
                        }
                        Text(row.item.store.label + " · " + amount,
                            color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                        if (row.action == StoreAction.REVIEW) Text(stringResource(if (row.ambiguous)
                            Res.string.store_ambiguous else Res.string.store_review), color = colors.secondary,
                            style = MaterialTheme.typography.bodyMedium)
                    }
                    Text(stringResource(when (row.action) {
                        StoreAction.ADD -> Res.string.store_add
                        StoreAction.UPDATE -> Res.string.store_update
                        StoreAction.UNCHANGED -> Res.string.store_same
                        StoreAction.TRASHED -> Res.string.store_trash
                        StoreAction.REVIEW -> Res.string.v2_game_check
                    }), Modifier.widthIn(max = if (compact) 76.dp else 180.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (row.action == StoreAction.REVIEW) colors.error else colors.onSurfaceVariant)
                }
                HorizontalDivider()
            }
        }
    }
    HorizontalDivider()
    val hidden = selected.size - visible.count { it in selected }
    if (hidden > 0) Text(stringResource(Res.string.store_hidden, hidden), style = MaterialTheme.typography.labelMedium,
        color = colors.tertiary)
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
        itemVerticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(Res.string.v2_game_selected, selected.size, selected.count { it.action == StoreAction.ADD },
            selected.count { it.action == StoreAction.UPDATE }), style = MaterialTheme.typography.bodySmall)
        OutlinedButton(skip, enabled = idle, shape = PanelShape) { Text(stringResource(Res.string.v2_game_skip)) }
        Button({ confirm(plan.rows.filter { it in selected }) }, Modifier.testTag("storeConfirm"),
            shape = PanelShape, enabled = idle && selected.isNotEmpty()) {
            Text(stringResource(Res.string.store_apply_batch, selected.size))
        }
    }
}
