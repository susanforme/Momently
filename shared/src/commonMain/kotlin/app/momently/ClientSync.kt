package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.momently.data.*
import app.momently.data.providers.OnlineMetadata
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

internal interface ClientReader {
    val steamIcons: SteamIconFiles? get() = null
    suspend fun readClient(platform: PlatformSource, choose: Boolean, language: String): ClientScan?
}

@Composable
internal fun ClientSyncButton(initial: PlatformSource) {
    val context = LocalSources.current
    val reader = context.files as? ClientReader ?: return
    val progress = context.store.clientProgress ?: return
    val service = context.service as? OnlineMetadata
    var open by remember { mutableStateOf(false) }
    StitchOutlinedButton({ open = true }, Modifier.testTag("clientOpen")) {
        StitchIcon(Glyph.Refresh, Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(stringResource(Res.string.client_entry))
    }
    if (open) ClientSyncDialog(initial, progress, reader, service) { open = false }
}

private val PlatformSource.help get() = when (this) {
    PlatformSource.STEAM -> Res.string.client_steam
    PlatformSource.PSN -> Res.string.client_psn
    PlatformSource.SWITCH -> Res.string.client_switch
    PlatformSource.GOG -> Res.string.client_gog
    PlatformSource.EPIC -> Res.string.client_epic
}

@Composable
internal fun ClientSyncDialog(
    initial: PlatformSource, store: ClientProgressStore, reader: ClientReader,
    service: OnlineMetadata? = null, close: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val language = preferredMetadataLanguage()
    var platform by remember { mutableStateOf(initial) }
    var plan by remember { mutableStateOf<ProgressReview?>(null) }
    var busy by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<StringResource?>(null) }
    var saved by remember { mutableIntStateOf(0) }
    val review = plan
    val choices = remember(review) { mutableStateMapOf<String, String?>() }
    fun scan(folder: Boolean = false, online: Boolean = false) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                val result = if (online) ClientScan(checkNotNull(service).epicAchievements(language))
                    else reader.readClient(platform, folder, language) ?: return@launch
                if (result.snapshots.isNotEmpty()) plan = store.review(result.snapshots)
                error = when {
                    result.incomplete -> Res.string.client_partial
                    result.snapshots.isEmpty() -> Res.string.client_empty
                    else -> null
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                error = when (e) {
                    is StoreCredentialException, is ProviderAccessException, is StoreSessionExpiredException,
                    is StoreSignInUnavailableException -> Res.string.client_auth
                    is ProviderBusyException -> Res.string.metadata_busy
                    else -> Res.string.client_failure
                }
            } finally { busy = false }
        }
    }
    fun save() {
        if (review == null || choices.isEmpty() || saving) return
        val selected = choices.toMap()
        saving = true
        scope.launch {
            try {
                saved = store.confirm(review, selected).distinct().size
                error = null
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                plan = null
                error = if (e is ImportChangedException) Res.string.store_stale else Res.string.store_error
            } finally { saving = false }
        }
    }
    StitchAlertDialog(
        onDismissRequest = { if (!saving) close() },
        title = { Text(stringResource(Res.string.client_entry)) },
        dismissButton = {
            StitchTextButton(close, Modifier.testTag("clientCancel"), enabled = !saving) {
                Text(stringResource(when {
                    saved > 0 -> Res.string.metadata_close
                    review != null -> Res.string.achievement_skip
                    else -> Res.string.cancel_label
                }))
            }
        },
        confirmButton = {
            if (saved == 0 && !busy && !saving) {
                if (review == null) {
                    StitchButton({ scan() }, Modifier.testTag("clientCheck")) { Text(stringResource(Res.string.client_auto)) }
                } else {
                    StitchButton(::save, Modifier.testTag("clientConfirm"), enabled = choices.isNotEmpty()) {
                        Text(stringResource(Res.string.achievement_confirm, choices.size))
                    }
                }
            }
        },
        scrollBody = false,
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                error?.let {
                    Text(stringResource(it), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        color = MaterialTheme.colorScheme.error)
                }
                when {
                    saved > 0 -> Text(stringResource(Res.string.client_saved, saved),
                        Modifier.testTag("clientSaved").semantics { liveRegion = LiveRegionMode.Polite })
                    saving || busy -> {
                        Text(stringResource(Res.string.client_check), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                        StitchProgress(Modifier.fillMaxWidth())
                    }
                    review == null -> LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        item {
                            Text(stringResource(Res.string.client_source), style = MaterialTheme.typography.labelLarge)
                            val options = PlatformSource.entries.map { SelectOption(it.label, "client${it.name}", it == platform) }
                            StitchSelect(platform.label, "clientSelect", options, Modifier.fillMaxWidth(), field = true) {
                                platform = PlatformSource.entries[it]
                                error = null
                            }
                        }
                        item { Text(stringResource(platform.help), style = MaterialTheme.typography.bodyMedium) }
                        if (platform == PlatformSource.EPIC && service != null) item {
                            StitchOutlinedButton({ scan(online = true) }, Modifier.testTag("clientOnline")) {
                                Text(stringResource(Res.string.client_online))
                            }
                        }
                        item {
                            StitchTextButton({ scan(folder = true) }, Modifier.testTag("clientFolder")) {
                                Text(stringResource(Res.string.client_folder))
                            }
                        }
                    }
                    else -> ClientReview(review, choices) { plan = null; error = null }
                }
            }
        },
    )
}

private fun ProgressOwner.caption() = listOf(title, platform, edition).filter(String::isNotBlank).joinToString(" · ")

@Composable
internal fun PlatformSnapshot.summary(): String {
    if (platform == PlatformSource.SWITCH) {
        val duration = mediaDuration(totalMinutes, DurationStyle.Exact)
        return if (days.isEmpty()) duration else stringResource(Res.string.client_daily, days.size, duration)
    }
    val count = awards.count { it.unlocked }
    return if (complete) stringResource(Res.string.achievements_view_count, count, awards.size)
        else stringResource(Res.string.client_earned, count)
}

@Composable
private fun ClientReview(review: ProgressReview, choices: MutableMap<String, String?>, back: () -> Unit) {
    val groups = remember(review) { review.rows.groupBy { it.snapshot.origin to it.snapshot.accountId } }
    val accounts = remember(groups) { groups.keys.toList() }
    var account by remember { mutableIntStateOf(0) }
    val group = accounts[account]
    val rows = groups.getValue(group)
    val destinations = remember(group) { mutableStateMapOf<String, ProgressOwner>() }
    var selecting by remember(group) { mutableStateOf<ProgressChange?>(null) }
    var filter by remember(group) { mutableStateOf("") }
    val filtered = remember(group, filter) {
        rows.filter { filter.isBlank() || it.snapshot.title.contains(filter.trim(), true) ||
            it.snapshot.externalId.contains(filter.trim(), true) }
    }
    val eligible = remember(filtered) { filtered.filter { it.changed } }
    val selected = eligible.isNotEmpty() && eligible.all { it.snapshot.identity in choices }
    fun choose(row: ProgressChange, on: Boolean) {
        val key = row.snapshot.identity
        if (on) choices[key] = (row.owner ?: destinations[key])?.id else choices.remove(key)
    }
    key(group) {
        LazyColumn(Modifier.fillMaxWidth().testTag("clientRows"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                StitchTextButton(back, Modifier.testTag("clientBack")) { Text(stringResource(Res.string.client_back)) }
                Text(stringResource(Res.string.client_review), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(Res.string.client_source_account), style = MaterialTheme.typography.labelLarge)
                val options = accounts.mapIndexed { i, (origin, id) ->
                    SelectOption("$origin · $id", "clientAccount$i", i == account)
                }
                if (options.size > 1) StitchSelect(options[account].label, "clientAccounts", options,
                    Modifier.fillMaxWidth(), field = true) {
                    choices.clear()
                    account = it
                } else Text(options.single().label)
            }
            if (rows.size > 5) item {
                StitchTextField(filter, { filter = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(stringResource(Res.string.client_find)) })
            }
            if (eligible.size > 1) item {
                StitchTextButton({ eligible.forEach { choose(it, !selected) } }, Modifier.testTag("clientAll")) {
                    StitchCheckbox(selected, null)
                    Text(stringResource(Res.string.client_all))
                }
            }
            items(filtered, key = { it.snapshot.identity }) { row ->
                val snap = row.snapshot
                val id = snap.identity
                val chosen = id in choices
                val owner = row.owner ?: destinations[id]
                HorizontalDivider()
                Row(Modifier.fillMaxWidth().testTag("clientRow-$id")
                    .toggleable(chosen, enabled = row.changed, role = Role.Checkbox) { choose(row, it) }
                    .padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StitchCheckbox(chosen, null, enabled = row.changed)
                    Column(Modifier.weight(1f)) {
                        Text(snap.title, style = MaterialTheme.typography.titleSmall)
                        Text(snap.externalId, style = MaterialTheme.typography.labelSmall)
                        val summary = snap.summary()
                        val old = row.previous?.summary()
                        Text(if (old == null || old == summary) summary else "$old → $summary",
                            style = MaterialTheme.typography.bodySmall)
                        if (row.added > 0) Text(stringResource(Res.string.client_added, row.added),
                            style = MaterialTheme.typography.labelMedium)
                        Text(when {
                            row.blocked -> stringResource(Res.string.client_blocked)
                            !row.changed -> stringResource(Res.string.client_same)
                            owner != null -> stringResource(Res.string.client_matched, owner.caption())
                            else -> stringResource(Res.string.client_new)
                        }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (row.changed && row.owner == null && review.owners.isNotEmpty()) {
                    StitchTextButton({ selecting = row }, Modifier.testTag("clientLink-$id")) {
                        Text(if (owner == null && row.suggested != null) stringResource(Res.string.client_new_hint,
                            checkNotNull(row.suggested).caption()) else stringResource(Res.string.client_link))
                    }
                }
            }
        }
    }
    selecting?.let { row ->
        ChooseProgressOwner(review, row, { selecting = null }) { owner ->
            if (owner == null) destinations.remove(row.snapshot.identity) else destinations[row.snapshot.identity] = owner
            choose(row, true)
            selecting = null
        }
    }
}

@Composable
private fun ChooseProgressOwner(review: ProgressReview, row: ProgressChange, close: () -> Unit, pick: (ProgressOwner?) -> Unit) {
    var search by remember { mutableStateOf("") }
    val results = remember(search) {
        review.owners.filter { review.canLink(row, it) && it.caption().contains(search.trim(), true) }
            .sortedByDescending { it == row.suggested }
    }
    StitchAlertDialog(close, confirmButton = {
        StitchTextButton(close) { Text(stringResource(Res.string.cancel_label)) }
    }, title = { Text(row.snapshot.title) }, scrollBody = false, text = {
        Column {
            StitchTextField(search, { search = it }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(stringResource(Res.string.client_find)) })
            StitchTextButton({ pick(null) }) { Text(stringResource(Res.string.client_new)) }
            LazyColumn {
                items(results, key = { it.id }) { game ->
                    StitchTextButton({ pick(game) }, Modifier.fillMaxWidth().testTag("clientMatch-${game.id}")) {
                        Text(game.caption() + " · " + game.id.takeLast(6))
                    }
                }
            }
        }
    })
}
