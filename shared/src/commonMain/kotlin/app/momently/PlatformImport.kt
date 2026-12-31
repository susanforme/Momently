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
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

class LocalStoreImport internal constructor(
    val title: StringResource,
    val help: StringResource,
    val failure: StringResource,
    val pick: suspend (String) -> StoreBatch?,
)

internal interface StoreFolderPicker {
    val epicImport: LocalStoreImport
    suspend fun pickFolder(store: GameStore, read: suspend (String) -> StoreBatch): StoreBatch?
}

internal val GameStore.label get() = if (this == GameStore.STEAM) "Steam" else "Epic Games"
internal fun Game.storeLabels() = holdings.map { it.item.store.label }.distinct().joinToString(" / ")

internal class GameImportAction(val hasSavedAccount: Boolean, val launch: () -> Unit)

// Own the open sheet above both placements so resizing the library preserves the preview.
@Composable
internal fun rememberGameImportAction(library: GameLibrary, embedded: Boolean = false, open: (String) -> Unit): GameImportAction? {
    val sources = LocalSources.current
    val service = sources.service as? PlatformLibrary ?: return null
    var show by remember { mutableStateOf(false) }
    var saved by remember(service) { mutableStateOf<String?>(null) }
    LaunchedEffect(service) {
        try { saved = service.steamAccount() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* One-time entry and local files still work. */ }
    }
    if (show) key(service, library) {
        StoreSheet(service, sources.files, library, embedded, saved, { saved = it }, { show = false }) {
            show = false
            open(it)
        }
    }
    return GameImportAction(saved != null) { show = true }
}

@Composable
internal fun StoreEntry(library: GameLibrary, open: (String) -> Unit) {
    val action = rememberGameImportAction(library, open = open) ?: return
    StitchButton(action.launch, Modifier.fillMaxWidth().testTag("storeEntry")) {
        Text(stringResource(if (action.hasSavedAccount) Res.string.store_check else Res.string.store_entry))
    }
    Text(stringResource(Res.string.store_help), style = MaterialTheme.typography.labelMedium)
    HorizontalDivider()
}

private data class Preview(val rows: List<StorePreview>, val skipped: Int, val onlineSteam: Boolean)

internal class StoreSignInOption(
    val summary: StringResource,
    val action: StringResource,
    val help: StringResource,
    val waiting: StringResource,
    val safety: StringResource,
    val retry: StringResource,
    val unavailable: StringResource = retry,
)

internal expect fun additionalStoreSignIn(store: GameStore): StoreSignInOption?

private val steamSignIn = StoreSignInOption(
    summary = Res.string.store_steam_options,
    action = Res.string.store_steam_sign_in,
    help = Res.string.store_steam_sign_in_help,
    waiting = Res.string.store_steam_connecting,
    safety = Res.string.store_steam_safety,
    retry = Res.string.store_steam_retry,
)

private fun storeOption(store: GameStore) = if (store == GameStore.STEAM) steamSignIn else additionalStoreSignIn(store)

private fun PlatformLibrary.signInOption(store: GameStore) = storeOption(store)?.takeIf { supportsSignIn(store) }

// Each request owns its short-lived challenge. Never save it in a form, URI or navigation state.
private class SignInAttempt(val option: StoreSignInOption, val sync: Boolean) {
    var qr by mutableStateOf<String?>(null)
    var job: Job? = null
}

@Composable
private fun StoreSheet(
    service: PlatformLibrary, files: BackupFiles, library: GameLibrary, embedded: Boolean, saved: String?,
    rememberId: (String?) -> Unit, close: () -> Unit, open: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val language = preferredMetadataLanguage()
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
    var login by remember { mutableStateOf<SignInAttempt?>(null) }
    val handler = LocalUriHandler.current
    val account = if (store == GameStore.STEAM) steamId.trim() else epicLabel.trim()
    val steam = store == GameStore.STEAM

    fun action(session: Boolean = false, error: StringResource = Res.string.store_failed, work: suspend () -> Unit) {
        if (busy || login != null) return
        busy = true
        failure = null
        scope.launch {
            try { work() }
            catch (e: CancellationException) { throw e }
            catch (_: StoreCredentialException) { failure = if (session) Res.string.store_session_secure else Res.string.store_secure }
            catch (_: StoreHiddenException) { failure = Res.string.store_private }
            catch (_: ProviderBusyException) { failure = Res.string.metadata_busy }
            catch (_: ProviderAccessException) { failure = Res.string.store_auth }
            catch (_: ImportChangedException) { review = null; failure = Res.string.store_stale }
            catch (_: Exception) { failure = when {
                session -> Res.string.store_session_secure
                committing -> Res.string.store_error
                else -> error
            } }
            finally { committing = false; busy = false }
        }
    }
    suspend fun preview(batch: StoreBatch?, onlineSteam: Boolean = false) {
        batch ?: return
        secret.clearText()
        keep = false
        val rows = library.previewStoreGames(batch.games)
        currentCoroutineContext().ensureActive()
        review = Preview(rows, batch.skipped + batch.games.size - rows.size, onlineSteam)
    }
    fun signIn(sync: Boolean, remember: Boolean) {
        val target = store
        if (busy || login != null) return
        val option = if (sync) storeOption(target) else service.signInOption(target)
        option ?: return
        secret.clearText()
        keep = false
        failure = null
        val attempt = SignInAttempt(option, sync)
        login = attempt
        attempt.job = scope.launch {
            try {
                val batch = if (sync) service.syncSignedIn(target, language)
                else service.signIn(target, remember, language) { value ->
                    if (target == GameStore.STEAM && isActive && login === attempt) attempt.qr = value
                }
                ensureActive()
                attempt.qr = null
                if (batch.games.isEmpty()) failure = Res.string.store_sign_in_empty else preview(batch, onlineSteam = target == GameStore.STEAM)
            } catch (error: Exception) {
                // A provider timeout may itself be a CancellationException. Only a cancelled
                // screen/request should suppress the retry instructions.
                ensureActive()
                failure = when (error) {
                    is StoreSignInCancelledException -> null
                    is StoreSignInUnavailableException -> option.unavailable
                    is StoreSessionExpiredException -> Res.string.store_session_expired
                    is StoreCredentialException -> Res.string.store_session_secure
                    is ProviderBusyException -> Res.string.metadata_busy
                    else -> if (sync) Res.string.store_session_retry else option.retry
                }
            } finally {
                attempt.qr = null
                if (login === attempt) login = null
            }
        }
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
        login?.let {
            login = null
            it.qr = null
            it.job?.cancel()
            return
        }
        if (review != null && !busy) { review = null; failure = null } else close()
    }
    var manual by remember { mutableStateOf(false) }
    if (manual) {
        val games by library.games.collectAsState(emptyList())
        GameEditor(library, null, games, created = open, dismiss = { manual = false })
        return
    }
    GameToolPage(::back, blocked = committing, embedded = embedded) {
        val compact = LocalShellCompact.current
        Surface(Modifier.safeDrawingPadding().imePadding().fillMaxSize().testTag("storeSheet").onPreviewKeyEvent {
                if (login != null && it.key == Key.Escape) {
                    if (it.type == KeyEventType.KeyUp) back()
                    true
                } else false
            },
            shape = androidx.compose.ui.graphics.RectangleShape,
            color = MaterialTheme.colorScheme.surfaceContainerLowest) {
            val attempt = login
            Column {
                SettingsDetailHeader(
                    stringResource(Res.string.v2_game_import),
                    stringResource(when {
                        attempt?.sync == true -> Res.string.cancel_label
                        attempt != null -> Res.string.store_cancel_sign_in
                        review != null && !busy -> Res.string.server_up
                        else -> Res.string.metadata_close
                    }),
                    ::back, Modifier.testTag("storeBack"), enabled = !committing,
                    action = if (attempt != null || compact || review != null || result != null) null else ({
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
                    failure?.let { Text(stringResource(it), Modifier.testTag("storeFailure").semantics { liveRegion = LiveRegionMode.Polite },
                        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    val plan = review
                    val ids = result
                    if (!compact && !scrollReview && plan != null) {
                        StoreChoices(store, saved != null, !busy, service::signInOption, files is StoreFolderPicker, plan.rows.size) { option ->
                            back()
                            store = option
                        }
                    }
                    when {
                        attempt != null -> StoreSignInWait(attempt, ::back)
                        ids != null -> {
                            Text(stringResource(Res.string.store_saved_count, ids.size),
                                Modifier.testTag("storeSaved").semantics { liveRegion = LiveRegionMode.Polite })
                            StitchButton({ open(ids.first()) }, Modifier.testTag("storeOpen"), enabled = !committing) { Text(stringResource(Res.string.store_open)) }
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
                                !busy, service::signInOption, files is StoreFolderPicker, shortcut = { option ->
                                if (option == GameStore.EPIC) openEpic(files is StoreFolderPicker)
                                else if (saved != null && steamId.trim() == saved && secret.text.isBlank()) {
                                    action {
                                        preview(service.steamGames(saved, "", false, language), onlineSteam = true)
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
                                    val option = storeOption(store)
                                    if (option != null) key(store) {
                                        StoreSignInActions(service, store, option, !busy, failure, ::signIn) { cleared ->
                                            action(session = true) {
                                                service.forgetSignIn(store)
                                                cleared()
                                            }
                                        }
                                    }
                                    Text(stringResource(if (steam) Res.string.store_steam else Res.string.store_epic),
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    OutlinedTextField(if (steam) steamId else epicLabel, {
                                        if (steam) {
                                            if (it != steamId) { keep = false; secret.clearText() }
                                            steamId = it.take(150)
                                        } else epicLabel = it.take(64)
                                    }, Modifier.fillMaxWidth().focusRequester(accountFocus).testTag("storeAccount"), enabled = !busy, singleLine = true,
                                        shape = PanelShape, colors = stitchFieldColors().copy(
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
                                            StitchTextButton({
                                                try { handler.openUri("https://steamcommunity.com/dev/apikey") }
                                                catch (_: Exception) { failure = Res.string.metadata_browse_failed }
                                            }) { Text(stringResource(Res.string.store_key_link)) }
                                            if (saved != null) StitchTextButton({ removing = true }, enabled = !busy) {
                                                Text(stringResource(Res.string.store_forget))
                                            }
                                        }
                                        if (secret.text.isNotBlank()) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                            .toggleable(keep, !busy, Role.Checkbox) { keep = it }, verticalAlignment = Alignment.CenterVertically) {
                                            StitchCheckbox(keep, null, enabled = !busy)
                                            Text(stringResource(Res.string.store_save))
                                        }
                                        StitchButton({ action {
                                            val key = secret.text.toString().trim()
                                            val batch = service.steamGames(account, key, keep, language)
                                            if (keep && key.isNotBlank()) {
                                                val id = service.steamAccount()
                                                rememberId(id)
                                                steamId = id.orEmpty()
                                            }
                                            preview(batch, onlineSteam = true)
                                        } }, Modifier.testTag("storeLoad").then(if (compact) Modifier.fillMaxWidth() else Modifier), shape = PanelShape,
                                            enabled = !busy && account.isNotBlank() && (bound || secret.text.isNotBlank())) {
                                            Text(stringResource(if (bound) Res.string.store_check else Res.string.store_load))
                                        }
                                    }
                                    if (!steam && files is StoreFolderPicker) {
                                        val local = files.epicImport
                                        Text(stringResource(local.help), style = MaterialTheme.typography.bodySmall)
                                        StitchOutlinedButton({
                                            action(error = local.failure) { preview(local.pick(account)) }
                                        }, Modifier.fillMaxWidth().testTag("storeLocalEpic"), enabled = !busy) {
                                            Text(stringResource(local.title))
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
        if (removing) StitchAlertDialog(onDismissRequest = { removing = false },
            text = { Text(stringResource(Res.string.store_forget_help)) },
            confirmButton = { StitchTextButton({
                removing = false
                action { service.forgetSteam(); rememberId(null); secret.clearText(); keep = false }
            }) { Text(stringResource(Res.string.store_forget)) } },
            dismissButton = { StitchTextButton({ removing = false }) { Text(stringResource(Res.string.server_up)) } })
    }
}

@Composable
private fun StoreSignInActions(
    service: PlatformLibrary, store: GameStore, option: StoreSignInOption, idle: Boolean,
    failure: StringResource?, start: (sync: Boolean, remember: Boolean) -> Unit, forget: (() -> Unit) -> Unit,
) {
    var account by remember { mutableStateOf<String?>(null) }
    var keep by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var lookupError by remember { mutableStateOf<StringResource?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    val configured = service.supportsSignIn(store)
    val expired = failure == Res.string.store_session_expired
    LaunchedEffect(refresh, expired) {
        lookupError = null
        if (expired) {
            account = null
            return@LaunchedEffect
        }
        try {
            val saved = service.signedInAccount(store)
            ensureActive()
            account = saved
        } catch (e: CancellationException) {
            throw e
        } catch (_: StoreSessionExpiredException) {
            lookupError = Res.string.store_session_expired
        } catch (_: Exception) {
            lookupError = Res.string.store_session_secure
        }
    }
    val saved = account.takeUnless { expired }
    val focus = remember { FocusRequester() }
    LaunchedEffect(saved) { if (saved != null || configured) focus.focusAfterLayout() }
    if (saved != null) {
        Text(stringResource(Res.string.store_session_account, saved), Modifier.testTag("storeSignedInAccount"),
            style = MaterialTheme.typography.titleSmall)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StitchButton({ start(true, false) }, Modifier.weight(1f).focusRequester(focus).testTag("storeSyncSignedIn"),
                enabled = idle, shape = PanelShape) {
                Text(stringResource(Res.string.store_session_sync))
            }
            StitchTextButton({ removing = true }, Modifier.testTag("storeForgetSignIn"), enabled = idle) {
                Text(stringResource(Res.string.store_session_forget))
            }
        }
    }
    lookupError?.let { error ->
        if (error != failure) Text(stringResource(error), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        if (error == Res.string.store_session_secure) {
            StitchTextButton({ refresh++ }, Modifier.testTag("storeSessionRetry"), enabled = idle) {
                Text(stringResource(Res.string.server_retry))
            }
        }
    }
    if (configured) {
        Text(stringResource(option.help), style = MaterialTheme.typography.bodyMedium)
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("storeRememberSignIn")
            .toggleable(keep, idle, Role.Checkbox) { keep = it }, verticalAlignment = Alignment.CenterVertically) {
            StitchCheckbox(keep, null, enabled = idle)
            Text(stringResource(Res.string.store_session_remember))
        }
        val modifier = Modifier.fillMaxWidth().testTag("storeSignIn")
        StitchButton({
            start(false, keep)
            keep = false
        }, if (saved == null) modifier.focusRequester(focus) else modifier, enabled = idle, shape = PanelShape) {
            Text(stringResource(if (saved == null) option.action else Res.string.store_session_again))
        }
    }
    if (configured || saved != null) {
        HorizontalDivider()
        Text(stringResource(Res.string.store_other_options), style = MaterialTheme.typography.titleSmall)
    }
    if (removing) StitchAlertDialog(onDismissRequest = { removing = false },
        text = { Text(stringResource(Res.string.store_session_forget_help, store.label)) },
        confirmButton = {
            StitchTextButton({
                removing = false
                forget { account = null; keep = false }
            }, Modifier.testTag("storeForgetSignInConfirm")) { Text(stringResource(Res.string.store_session_forget)) }
        },
        dismissButton = { StitchTextButton({ removing = false }) { Text(stringResource(Res.string.cancel_label)) } })
}

@Composable
private fun ColumnScope.StoreSignInWait(attempt: SignInAttempt, cancel: () -> Unit) {
    val option = attempt.option
    val qr = attempt.qr
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.focusAfterLayout() }
    Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(when {
            attempt.sync -> Res.string.store_session_wait
            qr == null -> option.waiting
            else -> Res.string.store_steam_scan
        }),
            Modifier.testTag("storeSignInStatus").semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.titleMedium)
        if (qr != null) {
            val description = stringResource(Res.string.store_steam_qr)
            Box(Modifier.background(Color.White).padding(12.dp).testTag("storeSignInQr")
                .clearAndSetSemantics { role = Role.Image; contentDescription = description }) {
                SteamSignInQr(qr)
            }
        }
        Text(stringResource(if (attempt.sync) Res.string.store_session_review else option.safety),
            style = MaterialTheme.typography.bodyMedium)
    }
    StitchOutlinedButton(cancel, Modifier.align(Alignment.CenterHorizontally).focusRequester(focus).testTag("storeSignInCancel")) {
        Text(stringResource(if (attempt.sync) Res.string.cancel_label else Res.string.store_cancel_sign_in))
    }
}

@Composable
private fun ColumnScope.StoreBody(
    compact: Boolean, reviewing: Boolean, content: @Composable ColumnScope.(Boolean) -> Unit,
) {
    BoxWithConstraints(Modifier.widthIn(max = 1024.dp).fillMaxWidth().weight(1f)) {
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
    selected: GameStore, saved: Boolean, idle: Boolean, signIn: (GameStore) -> StoreSignInOption?,
    folders: Boolean, count: Int? = null,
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
                Column(Modifier.padding(if (compact) 10.dp else 16.dp), verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp)) {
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
                            val login = signIn(option)
                            Text(stringResource(when {
                                option == GameStore.STEAM && saved -> Res.string.v2_game_prepared
                                login != null -> login.summary
                                option == GameStore.EPIC && folders -> Res.string.store_epic_folder
                                option == GameStore.EPIC -> Res.string.v2_game_epic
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
    val queryState = remember(plan) { TextFieldState() }
    val term = queryState.text.toString().trimStart()
    var filter by remember(plan) { mutableStateOf<StoreAction?>(null) }
    val counts = remember(plan) { plan.rows.groupingBy { it.action }.eachCount() }
    val language = preferredMetadataLanguage()
    val enabled = LocalAppearance.current?.data?.get(MediaKind.GAME).orEmpty()
    val lookup = LocalSources.current.steamNames
    val aliases = remember(plan, language, enabled) { mutableStateMapOf<String, List<String>>() }
    val visible = remember(plan, term, filter, aliases.size) { plan.rows.filter {
        (filter == null || it.action == filter) && (it.item.title.contains(term, true) ||
            aliases[it.item.externalId]?.any { name -> name.contains(term, true) } == true ||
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
            StitchSearch(queryState, stringResource(Res.string.store_search),
                Modifier.weight(1f).testTag("storeFilterTerm"))
            if (!compact) {
                StitchTextButton({ selected = defaults }, enabled = idle) { Text(stringResource(Res.string.store_select)) }
                StitchTextButton({ selected = emptySet() }, enabled = idle) { Text(stringResource(Res.string.selection_clear)) }
            }
        }
        if (compact) FlowRow {
            StitchTextButton({ selected = defaults }, enabled = idle) { Text(stringResource(Res.string.store_select)) }
            StitchTextButton({ selected = emptySet() }, enabled = idle) { Text(stringResource(Res.string.selection_clear)) }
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
                val appId = row.item.externalId
                // Only visible online import rows get optional labels. Never alter the reviewed batch.
                if (plan.onlineSteam && row.item.store == GameStore.STEAM && enabled.isNotEmpty() &&
                    language.startsWith("zh", true) && row.action != StoreAction.TRASHED && appId !in aliases) {
                    LaunchedEffect(lookup, appId, language, enabled) {
                        kotlinx.coroutines.delay(300)
                        try {
                            aliases[appId] = lookup.load(appId, language, ProviderId.WIKIDATA in enabled)
                                .sortedBy { metadataLanguageRank(it.language, language) }.map { it.name }
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { aliases[appId] = emptyList() }
                    }
                }
                Row(Modifier.fillMaxWidth().testTag("storeRow-" + row.item.externalId)
                    .toggleable(checked, idle && row.canConfirm, Role.Checkbox) {
                        selected = if (it) selected + row else selected - row
                    }.heightIn(min = 60.dp).padding(if (compact) 8.dp else 12.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    StitchCheckbox(checked, null, enabled = idle && row.canConfirm)
                    if (!compact) {
                        val frame = Modifier.size(44.dp, 64.dp).clip(MaterialTheme.shapes.small)
                        val id = row.gameId
                        if (id != null) MediaArtwork(MediaRef(MediaKind.GAME, id), row.item.title, frame)
                        else ArtworkFallback(MediaKind.GAME, row.item.title, frame)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text((aliases[appId].orEmpty() + listOfNotNull(row.localTitle, row.item.title)).distinct().joinToString(" / "),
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
        StitchOutlinedButton(skip, enabled = idle, shape = PanelShape) { Text(stringResource(Res.string.v2_game_skip)) }
        StitchButton({ confirm(plan.rows.filter { it in selected }) }, Modifier.testTag("storeConfirm"),
            shape = PanelShape, enabled = idle && selected.isNotEmpty()) {
            Text(stringResource(Res.string.store_apply_batch, selected.size))
        }
    }
}
