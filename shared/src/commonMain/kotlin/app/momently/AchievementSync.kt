package app.momently

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.momently.data.*
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.decodeToImageBitmap
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun rememberGameAchievements(gameId: String): List<GameAchievementSet>? {
    val store = LocalSources.current.store.achievementStore ?: return emptyList()
    var retry by remember(gameId) { mutableIntStateOf(0) }
    var error by remember(gameId) { mutableStateOf(false) }
    val data by produceState<List<GameAchievementSet>?>(null, gameId, store, retry) {
        value = null
        error = false
        try { store.observe(gameId).collect { value = it } }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = true }
    }
    if (error) {
        Text(stringResource(Res.string.achievement_read_failed), color = MaterialTheme.colorScheme.error)
        StitchTextButton({ retry++ }) { Text(stringResource(Res.string.library_retry)) }
    }
    return if (error) emptyList() else data
}

@Composable
private fun steamImageSource(): AchievementSource? {
    val enabled = ProviderId.STEAM in LocalAppearance.current?.data?.get(MediaKind.GAME).orEmpty()
    return (LocalSources.current.service as? AchievementSource).takeIf { enabled }
}

@Composable
internal fun MaintainSteamIcons() {
    val sources = LocalSources.current
    val art = sources.store.achievementStore?.art ?: return
    val files = (sources.files as? ClientReader)?.steamIcons
    val online = steamImageSource()
    LaunchedEffect(art, files, online) {
        try { art.maintain(files, online) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* Artwork is optional. Individual games can still retry. */ }
    }
}

@Composable
internal fun rememberSteamArt(appId: String, gameId: String): Map<Pair<String, Boolean>, String> {
    val sources = LocalSources.current
    val art = sources.store.achievementStore?.art ?: return emptyMap()
    val files = (sources.files as? ClientReader)?.steamIcons
    val online = steamImageSource()
    LaunchedEffect(art, files, online, appId, gameId) {
        try { art.resolve(gameId, files, online) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* Retain the previous links on transient failures. */ }
    }
    return key(art, appId) {
        val links by remember { art.links(appId) }.collectAsState(emptyMap())
        links
    }
}

@Composable
internal fun AchievementIcon(appId: String, item: GameAchievement, modifier: Modifier, fallback: String?) {
    val url = item.visibleIcon ?: fallback
    val colors = MaterialTheme.colorScheme
    val image = if (url == null) null else key(url) {
        val sources = LocalSources.current
        val store = sources.store.achievementStore
        val source = steamImageSource()
        val files = (sources.files as? ClientReader)?.steamIcons
        val bitmap by produceState<ImageBitmap?>(null, store, source, files) {
            try {
                val bytes = store?.icon(appId, url, source, files) ?: return@produceState
                value = withContext(Dispatchers.Default) { bytes.decodeToImageBitmap() }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* The offline badge remains usable. */ }
        }
        bitmap
    }
    if (image != null) Image(image, null, modifier.testTag("steamAchievementImage"))
    else Box(modifier.background(colors.surfaceContainerLow), contentAlignment = Alignment.Center) {
        StitchIcon(if (item.unlocked) Glyph.Star else Glyph.Crown, Modifier.size(20.dp),
            if (item.unlocked) colors.secondary else colors.onSurfaceVariant)
    }
}

@Composable
internal fun AchievementSyncButton(gameId: String?, modifier: Modifier = Modifier) {
    val sources = LocalSources.current
    val store = sources.store.achievementStore ?: return
    val source = sources.service as? AchievementSource ?: return
    var open by remember(gameId) { mutableStateOf(false) }
    StitchOutlinedButton({ open = true }, modifier.testTag("achievementSync")) {
        StitchIcon(Glyph.Refresh, Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(stringResource(Res.string.achievement_sync))
    }
    if (open) AchievementSyncDialog(store, source, gameId) { open = false }
}

private class AchievementResult(
    val target: AchievementTarget, val review: AchievementPreview? = null, val failure: StringResource? = null,
)

private suspend fun checkAchievements(
    store: AchievementStore, source: AchievementSource, targets: List<AchievementTarget>,
    account: String, secret: String, language: String, full: Boolean, progress: (Int) -> Unit,
): List<AchievementResult> {
    val results = mutableListOf<AchievementResult>()
    var stop: StringResource? = null
    for ((index, target) in targets.withIndex()) {
        currentCoroutineContext().ensureActive()
        if (stop != null) {
            results += AchievementResult(target, failure = Res.string.achievement_deferred)
            continue
        }
        progress(index + 1)
        try {
            val preview = store.preview(source, target, account, secret, language, full)
            results += AchievementResult(target, preview)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            val error = when (e) {
                is StoreHiddenException -> Res.string.achievement_private
                is ProviderBusyException -> Res.string.metadata_busy
                is StoreCredentialException -> Res.string.store_secure
                is ProviderAccessException -> Res.string.achievement_auth
                else -> Res.string.achievement_unavailable
            }
            if (e is ProviderBusyException || e is StoreCredentialException || e is ProviderAccessException) stop = error
            results += AchievementResult(target, failure = error)
        }
    }
    return results
}

@Composable
private fun AchievementChoice(label: String, tag: String, selected: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).testTag(tag).toggleable(selected, role = Role.Checkbox,
        onValueChange = change), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        StitchCheckbox(selected, null)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
internal fun AchievementSyncDialog(
    store: AchievementStore, source: AchievementSource, gameId: String?, close: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val language = preferredMetadataLanguage()
    val uriHandler = LocalUriHandler.current
    var all by remember { mutableStateOf<List<AchievementTarget>?>(null) }
    var saved by remember { mutableStateOf<String?>(null) }
    var account by remember { mutableStateOf("") }
    val secret = remember { TextFieldState() }
    DisposableEffect(secret) { onDispose { secret.clearText() } }
    var full by remember { mutableStateOf(false) }
    val onlineIcons = ProviderId.STEAM in LocalAppearance.current?.data?.get(MediaKind.GAME).orEmpty()
    var offline by remember(onlineIcons) { mutableStateOf(onlineIcons) }
    var iconProgress by remember { mutableIntStateOf(0) }
    var iconTotal by remember { mutableIntStateOf(0) }
    var iconFailures by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<StringResource?>(null) }
    var reviews by remember { mutableStateOf<List<AchievementResult>?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var writing by remember { mutableStateOf(false) }
    var savedCount by remember { mutableIntStateOf(0) }
    var revision by remember { mutableIntStateOf(0) }
    LaunchedEffect(store, gameId, revision) {
        all = null
        try {
            val list = store.targets().filter { gameId == null || it.gameId == gameId }
            saved = try { source.achievementAccount() }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { null }
            val accounts = list.mapNotNull { it.accountId }.distinct()
            account = saved?.takeIf { it in accounts || accounts.isEmpty() } ?: accounts.firstOrNull().orEmpty()
            all = list
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = Res.string.achievement_read_failed }
    }
    val targets = remember(all, account) { all.orEmpty().filter { it.accountId == null || it.accountId == account } }
    val accounts = remember(all) { all.orEmpty().mapNotNull { it.accountId }.distinct() }
    val results = reviews
    val displayed = remember(targets, results) { results ?: targets.map { AchievementResult(it) } }
    val available = remember(results, targets) {
        if (results == null) targets else results.filter { it.review != null }.map { it.target }
    }
    var selected by remember(available, account, results) {
        mutableStateOf<Set<String>>(available.mapTo(mutableSetOf()) { it.gameId })
    }
    val busy = progress > 0 || writing
    val eligible = account.matches(Regex("[1-9][0-9]{16}")) &&
        ((saved == account && secret.text.isBlank()) || secret.text.toString().trim().matches(Regex("[0-9a-fA-F]{32}")))
    fun reset() {
        reviews = null
        error = null
        revision++
    }
    fun start() {
        if (progress > 0 || writing || savedCount > 0) return
        val checked = targets.filter { it.gameId in selected }
        val key = secret.text.toString().trim()
        secret.clearText()
        progress = 1
        error = null
        scope.launch {
            try {
                reviews = checkAchievements(store, source, checked, account, key, language, full) { progress = it }
            } finally { progress = 0 }
        }
    }
    fun save() {
        if (progress > 0 || writing || savedCount > 0) return
        val chosen = results.orEmpty().filter { it.target.gameId in selected }.mapNotNull { it.review }
        writing = true
        scope.launch {
            try {
                store.confirm(chosen)
                savedCount = chosen.size
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                reset()
                error = if (e is ImportChangedException) Res.string.store_stale else Res.string.store_error
            } finally { writing = false }
            // This work can be stopped by closing the dialog. The database transaction is already complete.
            if (savedCount > 0 && offline) {
                val icons = chosen.flatMap { row ->
                    row.snapshot.items.mapNotNull { item -> item.visibleIcon?.let { row.snapshot.appId to it } }
                }.distinct()
                iconTotal = icons.size
                for ((appId, url) in icons) {
                    ensureActive()
                    try { store.icon(appId, url, source) }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: ProviderBusyException) {
                        iconFailures += iconTotal - iconProgress
                        iconProgress = iconTotal
                        break
                    }
                    catch (_: Exception) { iconFailures++ }
                    iconProgress++
                }
            }
        }
    }
    StitchAlertDialog(
        onDismissRequest = { if (!writing) close() },
        title = { Text(stringResource(Res.string.achievement_sync)) },
        dismissButton = {
            StitchTextButton(close, Modifier.testTag("achievementSkip"), enabled = !writing) {
                Text(stringResource(when {
                    savedCount > 0 || all?.isEmpty() == true -> Res.string.metadata_close
                    results != null -> Res.string.achievement_skip
                    else -> Res.string.cancel_label
                }))
            }
        },
        confirmButton = {
            when {
                savedCount > 0 || busy || all?.isEmpty() == true -> Unit
                all == null -> if (error != null) StitchTextButton({ reset() }) { Text(stringResource(Res.string.library_retry)) }
                results == null -> StitchButton(::start, Modifier.testTag("achievementCheck"),
                    enabled = eligible && selected.isNotEmpty()) {
                    Text(stringResource(Res.string.achievement_check, selected.size))
                }
                else -> {
                    StitchTextButton(::reset, Modifier.testTag("achievementAgain")) { Text(stringResource(Res.string.achievement_again)) }
                    if (available.isNotEmpty()) StitchButton(::save, Modifier.testTag("achievementConfirm"),
                        enabled = selected.isNotEmpty()) { Text(stringResource(Res.string.achievement_confirm, selected.size)) }
                }
            }
        },
        scrollBody = false,
        text = {
            LazyColumn(Modifier.fillMaxWidth().testTag("achievementSyncBody"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                error?.let { item { Text(stringResource(it), color = MaterialTheme.colorScheme.error) } }
                when {
                    savedCount > 0 -> item {
                        Text(stringResource(Res.string.achievement_saved, savedCount),
                            Modifier.testTag("achievementSaved").semantics { liveRegion = LiveRegionMode.Polite })
                        if (iconProgress < iconTotal) {
                            Text(stringResource(Res.string.achievement_icons_saving, iconProgress, iconTotal))
                            StitchProgress(Modifier.fillMaxWidth()) { iconProgress.toFloat() / iconTotal }
                        } else if (iconFailures > 0) {
                            Text(stringResource(Res.string.achievement_icons_failed, iconFailures))
                        }
                    }
                    all?.isEmpty() == true -> item { Text(stringResource(Res.string.achievement_missing)) }
                    busy || all == null -> item {
                        if (error == null) BusyBar(Modifier.fillMaxWidth())
                        if (progress > 0) Text(stringResource(Res.string.achievement_progress, progress, selected.size),
                            Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    }
                    else -> {
                        if (results == null) item {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(stringResource(Res.string.achievement_help), style = MaterialTheme.typography.bodySmall)
                                if (accounts.isNotEmpty()) {
                                    val options = accounts.mapIndexed { i, id -> SelectOption("Steam · $id", "syncSteamAccount$i", id == account) }
                                    StitchSelect("Steam · $account", "syncSteamAccount", options, Modifier.fillMaxWidth(), field = true) {
                                        secret.clearText()
                                        account = accounts[it]
                                    }
                                } else StitchTextField(account, {
                                    secret.clearText()
                                    account = it.trim().take(32)
                                }, Modifier.fillMaxWidth().testTag("achievementSteamId"), singleLine = true,
                                    label = { Text(stringResource(Res.string.achievement_steam_id)) })
                                val keyLabel = stringResource(if (saved == account) Res.string.achievement_use_saved else Res.string.store_key)
                                Text(keyLabel, style = MaterialTheme.typography.labelLarge)
                                BasicSecureTextField(secret, Modifier.fillMaxWidth().testTag("achievementSecret")
                                    .semantics { contentDescription = keyLabel }
                                    .background(MaterialTheme.colorScheme.surfaceContainerLow, PanelShape)
                                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, PanelShape).padding(14.dp),
                                    textObfuscationMode = TextObfuscationMode.Hidden,
                                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface))
                                StitchTextButton({
                                    try { uriHandler.openUri("https://steamcommunity.com/dev/apikey") }
                                    catch (_: Exception) { error = Res.string.metadata_browse_failed }
                                }) { Text(stringResource(Res.string.store_key_link)) }
                                AchievementChoice(stringResource(Res.string.achievement_full), "achievementFull", full) { full = it }
                                if (onlineIcons) AchievementChoice(stringResource(Res.string.achievement_icons),
                                    "achievementIcons", offline) { offline = it }
                            }
                        } else item {
                            Text(stringResource(Res.string.achievement_preview, account.takeLast(4)),
                                Modifier.testTag("achievementPreview").semantics { liveRegion = LiveRegionMode.Polite })
                        }
                        if (available.size > 1) item {
                            AchievementChoice(stringResource(Res.string.achievement_all), "achievementAll", selected.size == available.size) {
                                selected = if (it) available.mapTo(mutableSetOf()) { row -> row.gameId } else emptySet()
                            }
                        }
                        items(displayed, key = { it.target.gameId }) { row ->
                            val target = row.target
                            val id = target.gameId
                            val caption = target.title + " · " + target.appId
                            val preview = row.review
                            if (row.failure != null) {
                                Text(caption, style = MaterialTheme.typography.titleSmall)
                                Text(stringResource(row.failure), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            } else {
                                val label = if (preview == null) caption else {
                                    val earned = preview.snapshot.items.count { it.unlocked }
                                    caption + "\n" + stringResource(Res.string.achievement_summary,
                                        earned, preview.snapshot.items.size, preview.newUnlocks)
                                }
                                AchievementChoice(label, "achievementChoose-$id", id in selected) {
                                    selected = if (it) selected + id else selected - id
                                }
                            }
                        }
                    }
                }
            }
        },
    )
}
