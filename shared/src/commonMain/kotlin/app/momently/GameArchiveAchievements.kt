package app.momently

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.momently.data.steamAppId
import app.momently.data.PlatformSource
import app.momently.data.label
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

private const val ACHIEVEMENT_PAGE = 20

@Composable
internal fun GameArchiveAchievements(archive: GameArchive, titles: GameTitles) {
    val games = archive.games
    var edition by rememberSaveable { mutableStateOf<String?>(null) }
    val game = games.find { it.id == edition }
        ?: games.firstOrNull { game -> game.holdings.any { it.item.store == GameStore.STEAM } }
        ?: games.first()
    Column(Modifier.fillMaxWidth().testTag("gameAchievements"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (games.size > 1) {
            val options = games.mapIndexed { index, entry ->
                val details = entry.details
                val label = listOf(titles.primary(entry), details.platform, details.edition, details.device)
                    .filter(String::isNotBlank).joinToString(" · ")
                SelectOption(label, "achievementEdition$index", entry.id == game.id)
            }
            StitchSelect(options.first { it.checked }.label, "achievementEdition", options,
                Modifier.widthIn(max = 480.dp), field = true) { edition = games[it].id }
        }
        key(game.id) { EditionAchievements(game) }
    }
}

@Composable
private fun EditionAchievements(game: Game) {
    val store = LocalSources.current.store
    var retry by remember { mutableIntStateOf(0) }
    val link by remember(store, game.id, retry) {
        store.steamAppId(MediaRef(MediaKind.GAME, game.id)).map { Result.success(it) }
            .catch { emit(Result.failure(it)) }
    }.collectAsState(null)
    val snapshots = rememberGameAchievements(game.id)
    if (link?.isFailure == true) {
        Text(stringResource(Res.string.achievements_view_error), color = MaterialTheme.colorScheme.error)
        StitchTextButton({ retry++ }) { Text(stringResource(Res.string.library_retry)) }
        return
    }
    if (link == null || snapshots == null) {
        StitchProgress(Modifier.fillMaxWidth().testTag("achievementLoading"))
        return
    }
    val appId = link?.getOrNull()
    val local = rememberClientRecords(game.id).filter { it.platform != PlatformSource.STEAM || it.externalId == appId }
    val images = if (appId != null && (snapshots.isNotEmpty() || local.any { it.platform == PlatformSource.STEAM }))
        rememberSteamArt(appId, game.id) else emptyMap()
    val defaultPlatform = local.firstOrNull()?.platform ?: PlatformSource.entries.firstOrNull {
        it.label.equals(game.details.platform, true)
    } ?: if (game.holdings.any { it.item.store == GameStore.EPIC }) PlatformSource.EPIC else PlatformSource.STEAM
    ClientSyncButton(defaultPlatform)
    if (local.isNotEmpty()) {
        if (appId != null) AchievementSyncButton(game.id)
        ClientRecords(game.id, local, snapshots, images)
        val additional = snapshots.filter { web ->
            web.appId == appId && local.none { it.platform == PlatformSource.STEAM && it.accountId == web.accountId }
        }
        if (additional.isNotEmpty()) AchievementBoard(additional, images)
        return
    }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(Res.string.achievements_view_title), Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleMedium)
        if (appId != null) AchievementSyncButton(game.id)
    }
    if (appId == null) {
        var linking by remember { mutableStateOf(false) }
        val conflict = game.holdings.any { it.item.store == GameStore.STEAM }
        AchievementHint(if (conflict) Res.string.achievements_view_conflict else Res.string.achievements_view_missing,
            "achievementNotLinked")
        StitchOutlinedButton({ linking = true }, Modifier.testTag("achievementLink")) {
            Text(stringResource(if (conflict) Res.string.metadata_sources else Res.string.achievements_view_link))
        }
        if (linking) EntryMetadata(MediaKind.GAME, game.id, game.details.title,
            MetadataRequest(Res.string.metadata_sources) { linking = false })
        return
    }
    // Link and snapshot queries can re-emit in either order after a Steam relink.
    val active = snapshots.filter { it.appId == appId }
    if (active.isNotEmpty()) AchievementBoard(active, images)
    else {
        Text(stringResource(Res.string.achievements_view_app, appId), style = MaterialTheme.typography.labelMedium)
        AchievementHint(Res.string.achievements_view_pending, "achievementPending")
    }
}

@Composable
private fun AchievementHint(label: StringResource, tag: String) {
    Text(stringResource(label), Modifier.testTag(tag).semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

internal enum class UnlockFilter(val label: StringResource) {
    All(Res.string.achievements_view_all),
    Unlocked(Res.string.achievements_view_unlocked),
    Locked(Res.string.achievements_view_locked),
}

@Composable
internal fun AchievementBoard(
    snapshots: List<GameAchievementSet>, images: Map<Pair<String, Boolean>, String> = emptyMap(),
) {
    val preferred = preferredMetadataLanguage()
    val choices = remember(snapshots, preferred) {
        snapshots.sortedWith(compareByDescending<GameAchievementSet> { it.checkedAt }
            .thenBy { metadataLanguageRank(it.language, preferred) }).distinctBy { it.accountId to it.appId }
    }
    var selected by remember { mutableStateOf<Pair<String, String>?>(null) }
    val current = choices.firstOrNull { it.accountId == selected?.first && it.appId == selected?.second }
        ?: choices.firstOrNull() ?: return
    val labels = choices.map {
        stringResource(Res.string.achievements_view_account, it.accountId.takeLast(4), it.appId)
    }
    if (choices.size > 1) {
        val options = choices.mapIndexed { index, item ->
            val label = labels[index]
            val distinct = if (labels.count { it == label } > 1) "${index + 1} · $label" else label
            SelectOption(distinct, "achievementAccount$index", item === current)
        }
        StitchSelect(options.first { it.checked }.label, "achievementAccount", options,
            Modifier.widthIn(max = 480.dp), field = true) {
            selected = choices[it].accountId to choices[it].appId
        }
    } else Text(labels.single(), Modifier.testTag("achievementIdentity"),
        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    key(current.accountId, current.appId) { AchievementProgress(current, images) }
}

internal fun Long.achievementTime(zone: TimeZone): String {
    val time = Instant.fromEpochSeconds(this).toLocalDateTime(zone)
    return time.date.toString() + " " + time.time.toString().take(5)
}

@Composable
private fun AchievementProgress(snapshot: GameAchievementSet, images: Map<Pair<String, Boolean>, String>) {
    val type = MaterialTheme.typography
    val colors = MaterialTheme.colorScheme
    val zone = TimeZone.currentSystemDefault()
    val items = snapshot.items
    val count = remember(items) { items.count { it.unlocked } }
    ShelfRows {
        Column(Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (items.isNotEmpty()) {
                val progress = count.toFloat() / items.size
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(Res.string.achievements_view_count, count, items.size),
                        Modifier.weight(1f).testTag("achievementCount"), style = type.titleMedium)
                    Text("${count * 100 / items.size}%", style = type.titleMedium)
                }
                StitchProgress(Modifier.fillMaxWidth().testTag("achievementProgress")) { progress }
            }
            Text(stringResource(Res.string.achievements_view_checked, snapshot.checkedAt.achievementTime(zone)),
                style = type.bodySmall, color = colors.onSurfaceVariant)
        }
    }
    if (items.isEmpty()) {
        AchievementHint(Res.string.achievements_view_empty, "achievementEmpty")
        return
    }

    var filter by rememberSaveable { mutableStateOf(UnlockFilter.All.name) }
    var page by rememberSaveable { mutableIntStateOf(0) }
    val visible = remember(items, filter) {
        when (UnlockFilter.valueOf(filter)) {
            UnlockFilter.All -> items
            UnlockFilter.Unlocked -> items.filter { it.unlocked }
            UnlockFilter.Locked -> items.filterNot { it.unlocked }
        }
    }
    val start = remember { BringIntoViewRequester() }
    Box(Modifier.bringIntoViewRequester(start)) {
        ImportTabs {
            for (option in UnlockFilter.entries) {
                ImportTab(stringResource(option.label), "achievementFilter" + option.name, option.name == filter, true) {
                    filter = option.name
                    page = 0
                }
            }
        }
    }
    if (visible.isEmpty()) {
        AchievementHint(Res.string.achievements_view_filtered, "achievementNoMatches")
        return
    }
    // The archive already scrolls vertically. Bound the rows and icon requests even for 5,000 achievements.
    val last = visible.lastIndex / ACHIEVEMENT_PAGE
    val index = page.coerceIn(0, last)
    val from = index * ACHIEVEMENT_PAGE
    ShelfRows {
        visible.subList(from, minOf(from + ACHIEVEMENT_PAGE, visible.size)).forEachIndexed { offset, entry ->
            if (offset > 0) HorizontalDivider()
            key(entry.code) { AchievementRow(snapshot.appId, entry, zone, fallback = images[entry.code to entry.unlocked]) }
        }
    }
    if (last > 0) {
        val scope = rememberCoroutineScope()
        fun move(to: Int) {
            page = to
            scope.launch { start.bringIntoView() }
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically) {
            StitchTextButton({ move(index - 1) }, Modifier.testTag("achievementPrev"), enabled = index > 0) {
                Text(stringResource(Res.string.achievements_view_previous))
            }
            Text("${index + 1} / ${last + 1}", Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = type.labelMedium)
            StitchTextButton({ move(index + 1) }, Modifier.testTag("achievementNext"), enabled = index < last) {
                Text(stringResource(Res.string.achievements_view_next))
            }
        }
    }
}

@Composable
internal fun AchievementRow(
    appId: String, item: GameAchievement, zone: TimeZone, extra: String = "", fallback: String? = null,
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val secret = item.hidden && !item.unlocked
    val compact = LocalShellCompact.current || layoutFontScale > 1.25f
    val status = when {
        !item.unlocked -> stringResource(Res.string.achievements_view_locked)
        item.unlockedAt != null -> stringResource(Res.string.achievements_view_time, checkNotNull(item.unlockedAt).achievementTime(zone))
        else -> stringResource(Res.string.achievements_view_unlocked)
    }
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val icon = Modifier.size(if (compact) 44.dp else 52.dp).clip(PanelShape)
        if (secret) {
            // A hidden achievement must not leak its icon, name or description, even to accessibility services.
            Box(icon.background(colors.surfaceContainerLow), contentAlignment = Alignment.Center) {
                StitchIcon(Glyph.Crown, Modifier.size(20.dp), colors.onSurfaceVariant)
            }
        } else AchievementIcon(appId, item, icon, fallback)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(if (secret) stringResource(Res.string.achievements_view_hidden) else item.name, style = type.titleSmall)
            if (!secret && item.description.isNotBlank()) {
                Text(item.description, style = type.bodySmall, color = colors.onSurfaceVariant)
            }
            if (!secret && extra.isNotBlank()) Text(extra, style = type.labelSmall, color = colors.onSurfaceVariant)
            if (compact) Text(status, style = type.labelSmall, color = colors.onSurfaceVariant)
        }
        if (!compact) Text(status, style = type.labelMedium, color = colors.onSurfaceVariant)
    }
}
