package app.momently

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun ArchiveHeader(
    library: GameLibrary, game: Game, archive: GameArchive, titles: GameTitles, gallery: ((Screenshot?) -> Unit)?,
) {
    val details = game.details
    val ref = MediaRef(MediaKind.GAME, game.id)
    RequestSteamTitles(ref)
    val title = titles.primary(game)
    val store = LocalSources.current.store
    val snapshots by remember(library, game.id) {
        (library.catalog?.origins(game.id) ?: flowOf(emptyList())).catch { emit(emptyList()) }
    }.collectAsState(emptyList())
    val links by remember(store, ref) { store.links(ref).catch { emit(emptyList()) } }.collectAsState(emptyList())
    val facts = snapshots.filter { it.appliesTo(details) }
    val score = facts.find { it.field == GameFact.SCORE }
    val linked = links.firstOrNull { it.description.isNotBlank() } ?: links.firstOrNull()
    val original = (facts.filterNot { it.identity.source == GameCatalog.WIKI }.map { it.originalTitle } +
        links.filter { it.provider != ProviderId.WIKIDATA && it.description.isNotBlank() }.map { it.title } +
        game.holdings.map { it.item.title }).firstOrNull { it.isNotBlank() && !it.equals(details.title, true) }
    val aliases = titles.alternatives(game, original)
    val overview = facts.find { it.field == GameFact.OVERVIEW }?.value ?: linked?.description.orEmpty()
    val compact = LocalShellCompact.current
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth().padding(bottom = if (compact) 4.dp else 8.dp)) {
        val wide = !compact && maxWidth >= 830.dp * layoutFontScale
        val tiny = maxWidth < 330.dp * layoutFontScale
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 24.dp)) {
                val pictures = stringResource(Res.string.v2_shots_compact)
                MediaArtwork(ref, title, Modifier.width(if (wide) 160.dp else if (tiny) 80.dp else 96.dp)
                    .aspectRatio(if (wide) 160f / 220 else 2f / 3).clip(PanelShape)
                    .then(if (gallery == null) Modifier else Modifier.testTag("gameGallery").gameToolLauncher()
                        .clickable(onClickLabel = pictures, role = Role.Button) { gallery(null) }))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 4.dp)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
                        itemVerticalAlignment = Alignment.CenterVertically) {
                        if (!compact) Text(title, style = MaterialTheme.typography.headlineLarge,
                            fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
                        ArchiveBadge(details.status.label(), selected = true)
                        details.releaseDate?.let { ArchiveBadge(it.year.toString()) }
                        if (score != null) {
                            val label = stringResource(Res.string.archive_external_score)
                            ArchiveBadge(score.value + " / 10", Modifier.testTag("gameExternalScore")
                                .semantics(mergeDescendants = true) { contentDescription = label + " · " + score.identity.credit + " · " + score.value }, star = true)
                        }
                    }
                    if (aliases.isNotEmpty()) Text(aliases.joinToString(" · "), Modifier.testTag("gameOtherTitles"),
                        style = if (compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant)
                    val credits = listOf(Res.string.game_developer to details.developer, Res.string.game_publisher to details.publisher)
                        .filter { it.second.isNotBlank() }.map { (label, value) ->
                            if (compact) value else stringResource(label) + "  " + value
                        }
                    if (credits.isNotEmpty()) Text(credits.joinToString("   ·   "), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    val release = listOfNotNull(
                        details.genre.takeIf(String::isNotBlank),
                        details.releaseDate?.let { stringResource(Res.string.game_release) + "  " + it },
                    )
                    if (release.isNotEmpty()) Text(release.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant)
                    if (overview.isNotBlank()) {
                        if (!compact) Spacer(Modifier.height(4.dp))
                        ArchiveIntro(overview)
                    }
                    if (wide) {
                        Spacer(Modifier.height(8.dp))
                        ArchiveMetrics(archive, true)
                    }
                }
            }
            if (!wide) ArchiveMetrics(archive, false)
        }
    }
}

@Composable
private fun ArchiveBadge(value: String, modifier: Modifier = Modifier, selected: Boolean = false, star: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Surface(modifier, shape = RoundedCornerShape(50),
        border = if (selected) BorderStroke(1.dp, colors.outlineVariant) else null,
        color = if (selected) colors.surfaceContainer else colors.surfaceContainerLow) {
        Row(Modifier.padding(horizontal = if (LocalShellCompact.current) 8.dp else 10.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            if (star) {
                StitchIcon(Glyph.Star, Modifier.size(14.dp), colors.secondary)
                Spacer(Modifier.width(4.dp))
            }
            Text(value, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Medium,
                fontFamily = if (selected) null else FontFamily.Monospace)
        }
    }
}

@Composable
private fun ArchiveIntro(text: String) {
    var expanded by rememberSaveable(text) { mutableStateOf(false) }
    var overflow by remember(text) { mutableStateOf(false) }
    Column {
        Text(text, Modifier.testTag("gameOverview"), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!expanded) overflow = it.hasVisualOverflow })
        if (expanded || overflow) StitchTextButton({ expanded = !expanded }, Modifier.testTag("gameOverviewToggle"),
            contentPadding = PaddingValues(0.dp)) {
            Text(stringResource(if (expanded) Res.string.archive_collapse else Res.string.archive_expand))
            StitchIcon(if (expanded) Glyph.Unfold else Glyph.ChevronDown, Modifier.size(16.dp))
        }
    }
}

@Composable
private fun ArchiveMetrics(archive: GameArchive, wide: Boolean) {
    val colors = MaterialTheme.colorScheme
    val compact = LocalShellCompact.current
    val latest = archive.latestSession?.takeIf { it.date == archive.lastPlayed }
        ?.let { it.dateLabel(compact && it.date.year == archive.today.year) } ?: archive.lastPlayed?.toString()
    val dated = archive.lastPlayed != null
    val metrics = listOf(
        Triple(Glyph.Clock, Res.string.archive_total, when {
            archive.totalMinutes > 0 || dated -> mediaDuration(archive.totalMinutes)
            archive.games.any { it.knownPlaytimeMinutes == null } -> mediaDuration(null)
            else -> stringResource(Res.string.archive_platform_never)
        }),
        Triple(Glyph.Game, Res.string.archive_platforms, if (archive.platformCount > 0)
            stringResource(Res.string.archive_platform_count, archive.platformCount) else "—"),
        Triple(Glyph.Calendar, Res.string.archive_latest, latest ?: "—"),
        Triple(Glyph.Stats, Res.string.archive_month, if (dated) mediaDuration(archive.monthMinutes) else "—"),
    )
    val tags = listOf("groupMinutes", "gamePlatformCount", "gameLastPlayed", "gameMonthTime")
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        metrics.withIndex().chunked(if (wide) 4 else 2).forEach { row ->
            Row(Modifier.height(IntrinsicSize.Min).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp)) {
                for ((i, metric) in row) {
                    val (icon, label, value) = metric
                    Surface(Modifier.weight(1f).fillMaxHeight(), shape = PanelShape,
                        border = BorderStroke(1.dp, colors.outlineVariant), color = colors.surfaceContainerLow) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (!compact) StitchIcon(icon, Modifier.size(16.dp), colors.onSurfaceVariant)
                                Text(stringResource(label), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                            }
                            if (i == 2) {
                                Text(value, Modifier.testTag(tags[i]).padding(top = if (compact) 2.dp else 6.dp),
                                    fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
                            } else FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp),
                                itemVerticalAlignment = Alignment.CenterVertically) {
                                Text(value, Modifier.testTag(tags[i]), fontWeight = FontWeight.Bold,
                                    style = if (compact && i == 3) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineMedium)
                                val change = archive.monthlyChange
                                if (i == 3 && change != null) {
                                    val percentage = (if (change > 0) "+" else "") + change + "%"
                                    val description = stringResource(Res.string.game_form_month_change, percentage)
                                    Text(percentage, Modifier.testTag("gameMonthChange")
                                        .then(if (compact) Modifier else Modifier.background(colors.surfaceContainer, RoundedCornerShape(4.dp))
                                            .padding(horizontal = 6.dp, vertical = 2.dp))
                                        .semantics { contentDescription = description },
                                        fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall,
                                        color = if (compact) colors.onSurfaceVariant else colors.onSurface)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
