package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

internal val Game.hasKnownPlaytime get() = holdings.isEmpty() || storeMinutes != null || manualMinutes > 0

internal fun gameHours(minutes: Long): String {
    if (minutes in 1..5) return "<0.1"
    val tenths = minutes / 6 + if (minutes % 6 >= 3) 1 else 0
    return "${tenths / 10}.${tenths % 10}"
}

private fun updatedAt(time: Long): String {
    val stamp = Instant.fromEpochMilliseconds(time).toLocalDateTime(TimeZone.currentSystemDefault())
    return "${stamp.date} ${stamp.time.toString().take(5)}"
}

@Composable
internal fun GameDetailPage(
    library: GameLibrary, game: Game, games: List<Game>, close: () -> Unit, log: () -> Unit,
    edit: () -> Unit, content: @Composable ColumnScope.() -> Unit,
) {
    val compact = LocalShellCompact.current
    val colors = MaterialTheme.colorScheme
    val sources = LocalSources.current
    val screenshots = sources.store.screenshots
    var gallery by remember { mutableStateOf(false) }
    val count by remember(game.id, screenshots) {
        screenshots?.list(game.id)?.map { it.size }?.catch { /* The gallery has its own retry state. */ }
    }?.collectAsState(null) ?: remember { mutableStateOf<Int?>(null) }
    val focus = remember { FocusRequester() }
    val back = stringResource(Res.string.shelf_back)
    val details = game.details
    val pad = if (compact) 16.dp else 24.dp
    ShelfModal(close)
    Surface(Modifier.fillMaxSize().testTag("gameDetails").semantics { paneTitle = details.title },
        color = colors.surfaceContainerLowest) {
        Column {
            Row(Modifier.fillMaxWidth().heightIn(max = 120.dp).verticalScroll(rememberScrollState())
                .padding(start = pad - 8.dp, end = pad, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconButton(close, Modifier.focusRequester(focus).testTag("entryBack").semantics { contentDescription = back }) {
                    StitchIcon(Glyph.Back)
                }
                Text(details.title, Modifier.weight(1f).semantics { heading() }, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleLarge)
                if (screenshots != null) {
                    OutlinedButton({ gallery = true }, Modifier.testTag("gameGallery"), shape = PanelShape,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)) {
                        StitchIcon(Glyph.Grid, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(count?.let { stringResource(if (compact) Res.string.v2_game_gallery_small
                            else Res.string.v2_game_gallery, it) } ?: stringResource(Res.string.v2_shots_compact),
                            style = MaterialTheme.typography.labelMedium)
                    }
                }
                if (!compact) LogGame(log)
                CompactDetailSearch()
            }
            LaunchedEffect(game.id) { focus.requestFocus() }
            HorizontalDivider()
            Column(Modifier.weight(1f).widthIn(max = 1024.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(pad), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                GameSummary(library, game, games, edit)
                content()
                HorizontalDivider()
                EntryMetadata(MediaKind.GAME, game.id, details.title)
            }
            if (compact) {
                HorizontalDivider()
                Box(Modifier.fillMaxWidth().heightIn(max = 116.dp).verticalScroll(rememberScrollState())
                    .padding(horizontal = pad, vertical = 8.dp)) {
                    ExperienceCard(MediaKind.GAME, game.sessions.size, game.sessions.firstOrNull()?.date, "gameLog", log)
                }
            }
        }
    }
    if (gallery && screenshots != null) ScreenshotGallery(screenshots, sources.files, game.id) { gallery = false }
}

@Composable
private fun LogGame(action: () -> Unit, modifier: Modifier = Modifier) {
    Button(action, modifier.heightIn(min = if (LocalShellCompact.current) 48.dp else 36.dp).testTag("gameLogTop"),
        shape = PanelShape, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)) {
        StitchIcon(Glyph.Plus, Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(stringResource(Res.string.record_play))
    }
}

@Composable
private fun GameSummary(library: GameLibrary, game: Game, games: List<Game>, edit: () -> Unit) {
    val relations by library.relations.collectAsState(emptyList())
    val group = remember(game, games, relations) {
        gameGroup(game.id, games, relations).ifEmpty { listOf(game) }
            .sortedWith(compareByDescending<Game> { it.id == game.id }.thenByDescending { it.hasKnownPlaytime })
    }
    val details = game.details
    val origins by remember(library, game.id) { library.catalog?.origins(game.id)?.catch { emit(emptyList()) } }
        ?.collectAsState(emptyList()) ?: remember { mutableStateOf(emptyList<GameFactOrigin>()) }
    val colors = MaterialTheme.colorScheme
    val compact = LocalShellCompact.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = !compact && maxWidth >= 740.dp * layoutFontScale
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (wide) 24.dp else 12.dp)) {
                MediaArtwork(MediaRef(MediaKind.GAME, game.id), details.title,
                    Modifier.width(if (wide) 160.dp else 96.dp).aspectRatio(2f / 3f).clip(PanelShape))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        GameBadge(details.status.label())
                        val catalog = listOfNotNull(details.releaseDate?.year?.toString()) +
                            origins.map { it.identity.credit }.distinct()
                        if (catalog.isNotEmpty()) GameBadge(catalog.joinToString(" · "))
                        details.rating?.let { GameBadge(ratingText(it) + " / 10", star = true) }
                    }
                    val subtitle = listOfNotNull(origins.firstOrNull()?.originalTitle?.takeUnless {
                        it.isBlank() || it.equals(details.title, true)
                    }, details.developer.takeIf(String::isNotBlank), details.publisher.takeIf(String::isNotBlank)).distinct()
                    if (subtitle.isNotEmpty()) Text(subtitle.joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                    TextButton(edit, Modifier.testTag("gameEdit"), contentPadding = PaddingValues(horizontal = 4.dp)) {
                        StitchIcon(Glyph.Edit, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(Res.string.game_edit))
                    }
                    if (wide) GameMetrics(group, true)
                }
            }
            if (!wide) GameMetrics(group, false)
        }
    }
    Text(stringResource(if (compact) Res.string.v2_game_platforms else Res.string.v2_game_editions),
        Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
    ShelfRows {
        group.forEachIndexed { index, version ->
            if (index > 0) HorizontalDivider()
            val info = version.details
            val edition = listOf(info.platform, info.edition).filter { it.isNotBlank() }
            val manual = version.holdings.isEmpty() || version.storeMinutes == null && version.manualMinutes > 0
            if (manual) {
                HoldingRow(info.platform.ifBlank { stringResource(Res.string.store_manual) },
                    listOfNotNull(info.edition.takeIf { it.isNotBlank() },
                        stringResource(Res.string.v2_game_sessions, version.sessions.size)).joinToString(" · "),
                    version.manualMinutes, null)
            }
            version.holdings.forEachIndexed { i, (item, time) ->
                if (manual || i > 0) HorizontalDivider()
                val account = if (item.accountId == "local") "" else " · …" + item.accountId.takeLast(4)
                val id = if (item.store == GameStore.STEAM) "AppID " + item.externalId else item.externalId
                val source = when {
                    item.minutes != null -> stringResource(Res.string.v2_game_snapshot)
                    item.store == GameStore.EPIC -> stringResource(Res.string.v2_game_local)
                    else -> stringResource(Res.string.store_unknown)
                }
                HoldingRow(item.store.label + account,
                    (edition + id + source).distinct().joinToString(" · "), item.minutes, time)
            }
        }
    }
    if (group.any { it.storeMinutes != null && it.manualMinutes > 0 })
        Text(stringResource(Res.string.store_overlap), style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun GameBadge(value: String, star: Boolean = false) {
    Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (star) {
                StitchIcon(Glyph.Star, Modifier.size(14.dp), MaterialTheme.colorScheme.secondary)
                Spacer(Modifier.width(4.dp))
            }
            Text(value, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun GameMetrics(group: List<Game>, wide: Boolean) {
    val holdings = group.flatMap { it.holdings }
    val missing = holdings.filter { it.item.minutes == null }
    val minutes = group.sumOf { it.totalMinutes }
    val known = when {
        group.none { it.hasKnownPlaytime } -> stringResource(Res.string.v2_game_unknown)
        minutes < 60 -> durationLabel(minutes)
        else -> stringResource(Res.string.v2_game_hours, gameHours(minutes))
    }
    val unknown = missing.map { it.item.store.label }.distinct().joinToString(" · ").takeIf { it.isNotEmpty() }
        ?.plus(" (${missing.size})") ?: "0"
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GameMetric(stringResource(Res.string.v2_game_known), known, "groupMinutes")
        GameMetric(stringResource(Res.string.v2_game_unknown_sources), unknown, "unknownHoldings")
        if (wide) GameMetric(stringResource(Res.string.v2_game_updated),
            holdings.maxOfOrNull { it.updatedAt }?.let(::updatedAt) ?: "—", "gameUpdated")
    }
}

@Composable
private fun RowScope.GameMetric(label: String, value: String, tag: String) {
    Surface(Modifier.weight(1f).fillMaxHeight(), shape = PanelShape, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, modifier = Modifier.testTag(tag), style = if (tag == "groupMinutes")
                MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleSmall)
        }
    }
}

@Composable
private fun HoldingRow(title: String, description: String, minutes: Long?, time: Long?) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(description, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        Column(Modifier.widthIn(max = if (LocalShellCompact.current) 94.dp else 152.dp),
            horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (minutes == null) {
                Surface(shape = RoundedCornerShape(50), color = colors.secondaryContainer) {
                    Text(stringResource(Res.string.v2_game_unknown), Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelMedium, color = colors.onSecondaryContainer)
                }
            } else {
                val amount = when {
                    minutes < 60 -> durationLabel(minutes)
                    LocalShellCompact.current -> gameHours(minutes) + "h"
                    else -> stringResource(Res.string.v2_game_hours, gameHours(minutes))
                }
                val exact = durationLabel(minutes)
                Text(amount, Modifier.semantics { contentDescription = exact },
                    style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Monospace)
            }
            if (time != null && !LocalShellCompact.current) Text(updatedAt(time),
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
}
