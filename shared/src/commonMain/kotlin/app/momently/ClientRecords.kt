package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.momently.data.*
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.catch
import kotlinx.datetime.TimeZone
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun rememberClientRecords(id: String): List<PlatformSnapshot> {
    val store = LocalSources.current.store.clientProgress ?: return emptyList()
    var failed by remember(id) { mutableStateOf(false) }
    var retry by remember(id) { mutableIntStateOf(0) }
    val items by remember(store, id, retry) {
        store.observe(id).catch { failed = true }
    }.collectAsState(emptyList())
    if (failed) {
        Text(stringResource(Res.string.client_failure), color = MaterialTheme.colorScheme.error)
        StitchTextButton({ failed = false; retry++ }) { Text(stringResource(Res.string.library_retry)) }
    }
    return items
}

@Composable
internal fun ClientRecords(
    gameId: String, records: List<PlatformSnapshot>, online: List<GameAchievementSet>,
    images: Map<Pair<String, Boolean>, String> = emptyMap(),
) {
    val store = LocalSources.current.store.clientProgress ?: return
    var selected by remember { mutableStateOf<String?>(null) }
    val snap = records.firstOrNull { it.identity == selected } ?: records.first()
    val options = records.mapIndexed { index, row ->
        SelectOption("${row.platform.label} · ${row.origin} · …${row.accountId.takeLast(6)} · ${row.externalId}",
            "clientRecord$index", row == snap)
    }
    if (options.size > 1) StitchSelect(options.first { it.checked }.label, "clientRecords", options,
        Modifier.fillMaxWidth(), field = true) { selected = records[it].identity }
    else Text(options.single().label, style = MaterialTheme.typography.labelLarge)
    key(snap.identity) {
        val web = online.firstOrNull {
            snap.platform == PlatformSource.STEAM && it.accountId == snap.accountId && it.appId == snap.externalId
        }
        if (snap.platform == PlatformSource.SWITCH) SwitchHistory(snap) else AwardHistory(snap, web, if (snap.platform == PlatformSource.STEAM) images else emptyMap())
        var ask by remember { mutableStateOf(false) }
        var failed by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        if (failed) Text(stringResource(Res.string.store_stale), color = MaterialTheme.colorScheme.error)
        StitchTextButton({ ask = true }, Modifier.testTag("clientRemove")) {
            Text(stringResource(Res.string.client_remove))
        }
        if (ask) StitchAlertDialog({ ask = false }, confirmButton = {
            StitchButton({
                ask = false
                scope.launch {
                    try { store.remove(gameId, snap) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { failed = true }
                }
            }, Modifier.testTag("clientRemoveConfirm")) { Text(stringResource(Res.string.client_remove)) }
        }, dismissButton = {
            StitchTextButton({ ask = false }) { Text(stringResource(Res.string.cancel_label)) }
        }, text = { Text(stringResource(Res.string.client_warning)) })
    }
}

@Composable
private fun SwitchHistory(snap: PlatformSnapshot) {
    Text(snap.summary(), Modifier.testTag("clientCounter"), style = MaterialTheme.typography.titleMedium)
    snap.firstPlayedAt?.let {
        Text(stringResource(Res.string.client_first, it.achievementTime(TimeZone.currentSystemDefault())))
    }
    val days = remember(snap) { snap.days.entries.sortedByDescending { it.key } }
    ClientPages(days) { (day, amount) ->
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(day)
            Text(mediaDuration(amount, DurationStyle.Exact))
        }
    }
}

@Composable
private fun AwardHistory(
    local: PlatformSnapshot, online: GameAchievementSet?, images: Map<Pair<String, Boolean>, String>,
) {
    val icons = remember(online) { online?.items.orEmpty().associateBy { it.code } }
    // Combine on presentation only. Disconnecting one source never removes the other.
    val snap = remember(local, online) {
        if (online == null) local else {
            val rows = local.awards.associateBy { it.code }.toMutableMap()
            for (remote in online.items) {
                val old = rows[remote.code]
                rows[remote.code] = PlatformAward(remote.code, remote.name,
                    remote.unlocked || old?.unlocked == true, remote.unlockedAt ?: old?.unlockedAt,
                    remote.description.ifBlank { old?.description.orEmpty() }, remote.hidden || old?.hidden == true,
                    old?.progress, old?.target)
            }
            local.copy(awards = rows.values.toList(), complete = rows.size == online.items.size ||
                local.complete && rows.size == local.awards.size)
        }
    }
    Text(snap.summary(), Modifier.testTag("clientAwardCount"), style = MaterialTheme.typography.titleMedium)
    if (snap.complete && snap.awards.isNotEmpty()) {
        val ratio = snap.awards.count { it.unlocked }.toFloat() / snap.awards.size
        StitchProgress(Modifier.fillMaxWidth()) { ratio }
    }
    var filter by remember { mutableStateOf(UnlockFilter.All) }
    ImportTabs {
        for (option in UnlockFilter.entries) {
            ImportTab(stringResource(option.label), "clientFilter" + option.name, filter == option, true) { filter = option }
        }
    }
    val visible = remember(snap, filter) {
        snap.awards.filter { filter == UnlockFilter.All || it.unlocked == (filter == UnlockFilter.Unlocked) }
    }
    if (visible.isEmpty()) Text(stringResource(Res.string.achievements_view_filtered))
    val zone = TimeZone.currentSystemDefault()
    ClientPages(visible) { item ->
        val icon = icons[item.code]
        val detail = listOfNotNull(item.tier.takeIf { it.isNotBlank() }, item.progress?.let { progress ->
            item.target?.let { "$progress / $it" } ?: progress.toString()
        }).joinToString(" · ")
        val achievement = GameAchievement(item.code.take(256), item.name, item.description, item.hidden,
            icon?.icon, icon?.lockedIcon, item.unlocked, item.unlockedAt)
        AchievementRow(local.externalId, achievement, zone, detail, images[item.code to item.unlocked])
    }
}

@Composable
private fun <T> ClientPages(rows: List<T>, content: @Composable (T) -> Unit) {
    if (rows.isEmpty()) return
    var page by remember(rows) { mutableIntStateOf(0) }
    val last = rows.lastIndex / 20
    if (last > 0) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            StitchTextButton({ page-- }, enabled = page > 0) { Text(stringResource(Res.string.achievements_view_previous)) }
            Text("${page + 1} / ${last + 1}", Modifier.padding(top = 12.dp))
            StitchTextButton({ page++ }, enabled = page < last) { Text(stringResource(Res.string.achievements_view_next)) }
        }
    }
    ShelfRows {
        rows.subList(page * 20, minOf(rows.size, page * 20 + 20)).forEachIndexed { i, row ->
            if (i > 0) HorizontalDivider()
            content(row)
        }
    }
}
