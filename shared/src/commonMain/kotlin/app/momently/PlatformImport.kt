package app.momently

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.input.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

internal interface StoreFolderPicker {
    suspend fun pickFolder(store: GameStore, read: suspend (String) -> StoreBatch): StoreBatch?
}

private val GameStore.label get() = if (this == GameStore.STEAM) "Steam" else "Epic Games"
internal fun Game.storeLabels() = holdings.map { it.item.store.label }.distinct().joinToString(" / ")

@Composable
internal fun GameTimeBreakdown(library: GameLibrary, game: Game, games: List<Game>) {
    val relations by library.relations.collectAsState(emptyList())
    val group = remember(game, games, relations) { gameGroup(game.id, games, relations).ifEmpty { listOf(game) } }
    val unknown = stringResource(Res.string.store_unknown)
    val hasKnown = group.any { it.holdings.isEmpty() || it.storeMinutes != null || it.manualMinutes > 0 }
    Text(stringResource(if (group.size == 1) Res.string.game_total else Res.string.store_total),
        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(if (hasKnown) durationLabel(group.sumOf { it.totalMinutes }) else unknown,
        style = MaterialTheme.typography.headlineSmall, modifier = Modifier.testTag("groupMinutes"))
    if (group.size == 1 && game.holdings.isEmpty()) return
    for (version in group) {
        val edition = listOf(version.details.platform, version.details.edition).filter { it.isNotEmpty() }
        if (version.holdings.isEmpty() || version.storeMinutes == null && version.manualMinutes > 0) {
            Text((edition.ifEmpty { listOf(stringResource(Res.string.store_manual)) } +
                durationLabel(version.manualMinutes)).joinToString(" · "))
        }
        for ((item, time) in version.holdings) {
            val stamp = Instant.fromEpochMilliseconds(time).toLocalDateTime(TimeZone.currentSystemDefault())
            val amount = item.minutes
            val account = if (item.accountId == "local") "" else " · …" + item.accountId.takeLast(4)
            Text((listOf(item.store.label + account) + edition +
                if (amount == null) unknown else durationLabel(amount)).joinToString(" · "))
            Text(stringResource(Res.string.store_since, "${stamp.date} ${stamp.time.toString().take(5)}"),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (group.any { it.storeMinutes != null && it.manualMinutes > 0 })
        Text(stringResource(Res.string.store_overlap), style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun StoreEntry(library: GameLibrary, open: (String) -> Unit) {
    val sources = LocalSources.current
    val service = sources.service as? PlatformLibrary ?: return
    var show by remember { mutableStateOf(false) }
    var saved by remember(service) { mutableStateOf<String?>(null) }
    LaunchedEffect(service) {
        try { saved = service.steamAccount() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* One-time entry and local files still work. */ }
    }
    Button({ show = true }, Modifier.fillMaxWidth().testTag("storeEntry")) {
        Text(stringResource(if (saved == null) Res.string.store_entry else Res.string.store_check))
    }
    Text(stringResource(Res.string.store_help), style = MaterialTheme.typography.labelMedium)
    HorizontalDivider()
    if (show) StoreSheet(service, sources.files, library, saved, { saved = it }, { show = false }, open)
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
    fun back() {
        if (committing) return
        if (review != null && !busy) { review = null; failure = null } else close()
    }
    Dialog(::back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.safeDrawingPadding().imePadding().padding(12.dp).widthIn(max = 580.dp)
            .fillMaxWidth().heightIn(max = 660.dp).testTag("storeSheet"),
            shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(Res.string.store_entry), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(::back, enabled = !committing, modifier = Modifier.testTag("storeBack")) {
                        Text(stringResource(if (review != null && !busy) Res.string.server_up else Res.string.metadata_close))
                    }
                }
                if (busy) BusyBar(Modifier.fillMaxWidth())
                failure?.let { Text(stringResource(it), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                val plan = review
                val ids = result
                when {
                    ids != null -> {
                        Text(stringResource(Res.string.store_saved_count, ids.size),
                            Modifier.testTag("storeSaved").semantics { liveRegion = LiveRegionMode.Polite })
                        Button({ open(ids.first()) }, Modifier.testTag("storeOpen"), enabled = !committing) { Text(stringResource(Res.string.store_open)) }
                        if (steam) StoreEnrichment(library, ids) { committing = it }
                    }
                    plan != null -> StoreReview(plan, !busy) { rows ->
                        committing = true
                        action {
                            result = library.confirmStoreGames(rows)
                            review = null
                        }
                    }
                    else -> Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                            GameStore.entries.forEach { option ->
                                FilterChip(store == option, {
                                    keep = false
                                    store = option
                                    failure = null
                                    secret.clearText()
                                }, label = { Text(option.label) }, enabled = !busy,
                                    modifier = Modifier.testTag("store" + option.name))
                            }
                        }
                        Text(stringResource(if (steam) Res.string.store_steam else Res.string.store_epic),
                            style = MaterialTheme.typography.bodyMedium)
                        OutlinedTextField(if (steam) steamId else epicLabel, {
                            if (steam) {
                                if (it != steamId) { keep = false; secret.clearText() }
                                steamId = it.take(150)
                            } else epicLabel = it.take(64)
                        }, Modifier.fillMaxWidth().testTag("storeAccount"), enabled = !busy, singleLine = true,
                            label = { Text(stringResource(if (steam) Res.string.store_id else Res.string.store_alias)) })
                        if (steam) {
                            val label = stringResource(Res.string.store_key)
                            val bound = saved == account
                            Text(stringResource(if (bound) Res.string.store_saved else Res.string.store_key),
                                style = MaterialTheme.typography.labelLarge)
                            BasicSecureTextField(state = secret, enabled = !busy, textObfuscationMode = TextObfuscationMode.Hidden,
                                modifier = Modifier.fillMaxWidth().testTag("storeSecret").semantics { contentDescription = label }
                                    .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.small).padding(16.dp),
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
                            } }, Modifier.fillMaxWidth().testTag("storeLoad"),
                                enabled = !busy && account.isNotBlank() && (bound || secret.text.isNotBlank())) {
                                Text(stringResource(if (bound) Res.string.store_check else Res.string.store_load))
                            }
                        }
                        Text(stringResource(if (files is StoreFolderPicker) Res.string.store_desktop_files
                            else Res.string.store_mobile_files), style = MaterialTheme.typography.bodySmall)
                        OutlinedButton({ action { files.open()?.let { preview(read(it)) } } },
                            Modifier.fillMaxWidth().testTag("storeFile"), enabled = !busy) { Text(stringResource(Res.string.store_file)) }
                        if (files is StoreFolderPicker) OutlinedButton({
                            action { preview(files.pickFolder(store, ::read)) }
                        }, Modifier.fillMaxWidth().testTag("storeFolder"), enabled = !busy) { Text(stringResource(Res.string.store_folder)) }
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
private fun ColumnScope.StoreReview(plan: Preview, idle: Boolean, confirm: (List<StorePreview>) -> Unit) {
    val defaults = remember(plan) { plan.rows.filter { it.selectedByDefault }.toSet() }
    var selected by remember(plan) { mutableStateOf(defaults) }
    var term by remember(plan) { mutableStateOf("") }
    val counts = remember(plan) { plan.rows.groupingBy { it.action }.eachCount() }
    val visible = remember(plan, term) { plan.rows.filter {
        it.item.title.contains(term, true) || it.item.externalId.contains(term, true) || it.localTitle?.contains(term, true) == true
    } }
    Text(stringResource(Res.string.store_summary, counts[StoreAction.ADD] ?: 0, counts[StoreAction.UPDATE] ?: 0,
        counts[StoreAction.UNCHANGED] ?: 0, counts[StoreAction.REVIEW] ?: 0, plan.skipped + (counts[StoreAction.TRASHED] ?: 0)),
        style = MaterialTheme.typography.bodySmall)
    if (plan.rows.isEmpty()) { Text(stringResource(Res.string.store_empty)); return }
    OutlinedTextField(term, { term = it.trimStart() }, Modifier.fillMaxWidth(), singleLine = true,
        label = { Text(stringResource(Res.string.store_search)) })
    Row {
        TextButton({ selected = defaults }, enabled = idle) { Text(stringResource(Res.string.store_select)) }
        TextButton({ selected = emptySet() }, enabled = idle) { Text(stringResource(Res.string.selection_clear)) }
    }
    LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("storeRows")) {
        items(visible, key = { it.item.externalId }) { row ->
            val checked = row in selected
            Row(Modifier.fillMaxWidth().toggleable(checked, idle && row.canConfirm, Role.Checkbox) {
                selected = if (it) selected + row else selected - row
            }.heightIn(min = 48.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked, null, enabled = idle && row.canConfirm)
                Column(Modifier.weight(1f)) {
                    Text(listOfNotNull(row.localTitle, row.item.title).distinct().joinToString(" / "))
                    val before = row.previousMinutes ?: row.manualMinutes.takeIf { it > 0 }
                    val after = row.item.minutes ?: row.previousMinutes
                    val old = if (before == null || before == after) "" else durationLabel(before) + " → "
                    Text(row.item.store.label + " · " + row.item.externalId, style = MaterialTheme.typography.labelSmall)
                    Text(old + if (after == null) stringResource(Res.string.store_unknown) else durationLabel(after),
                        style = MaterialTheme.typography.bodyMedium)
                    Text(stringResource(when (row.action) {
                        StoreAction.ADD -> Res.string.store_add
                        StoreAction.UPDATE -> Res.string.store_update
                        StoreAction.UNCHANGED -> Res.string.store_same
                        StoreAction.TRASHED -> Res.string.store_trash
                        StoreAction.REVIEW -> if (row.ambiguous) Res.string.store_ambiguous else Res.string.store_review
                    }), style = MaterialTheme.typography.labelMedium,
                        color = if (row.action == StoreAction.REVIEW) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                }
            }
            HorizontalDivider()
        }
    }
    if (term.isNotBlank() && visible.count { it in selected } < selected.size)
        Text(stringResource(Res.string.store_hidden, selected.size - visible.count { it in selected }),
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary)
    Button({ confirm(plan.rows.filter { it in selected }) }, Modifier.fillMaxWidth().testTag("storeConfirm"),
        enabled = idle && selected.isNotEmpty()) { Text(stringResource(Res.string.store_confirm, selected.size)) }
}
