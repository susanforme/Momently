package app.momently

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.momently.media.*
import app.momently.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun StatsHero(period: ActivityPeriod, data: DashboardData, wide: Boolean, onClick: () -> Unit) {
    val ink = MaterialTheme.colorScheme.onPrimary
    val colors = MaterialTheme.colorScheme
    Surface(onClick, Modifier.fillMaxWidth().testTag("overviewHero"), shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.primary, contentColor = ink) {
        Row(Modifier.padding(if (wide) 24.dp else 16.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(if (wide) 8.dp else 4.dp)) {
                val title = stringResource(when {
                    period.undated -> Res.string.overview_hero_undated
                    period.week != null -> Res.string.overview_hero_week
                    period.month != null -> Res.string.overview_hero_month
                    period.year != null -> Res.string.overview_hero_year
                    else -> Res.string.overview_hero_all
                })
                val notes = listOfNotNull(
                    if (data.total > data.summary.minutes) stringResource(Res.string.overview_estimate) else null,
                    if (data.unknownCount > 0) stringResource(Res.string.overview_omitted, data.unknownCount) else null,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = if (wide) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall,
                        color = ink.copy(alpha = .8f))
                    if (notes.isNotEmpty()) Text(notes.joinToString(" "), style = MaterialTheme.typography.labelSmall,
                        color = ink.copy(alpha = .8f))
                }
                FlowRow(Modifier.fillMaxWidth(),
                    horizontalArrangement = if (wide) Arrangement.spacedBy(12.dp) else Arrangement.SpaceBetween,
                    itemVerticalAlignment = Alignment.CenterVertically) {
                    Text(if (data.total == 0L) stringResource(Res.string.overview_no_time) else mediaDuration(data.total),
                        style = MaterialTheme.typography.headlineLarge)
                    data.comparison?.let { change ->
                        val sign = if (change > 0) "+" else ""
                        Row(Modifier.background(colors.primaryContainer, RoundedCornerShape(50))
                            .padding(horizontal = if (wide) 10.dp else 8.dp, vertical = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (change != 0L) StitchIcon(Glyph.ArrowRight,
                                Modifier.size(14.dp).rotate(if (change > 0L) -90f else 90f), colors.onPrimaryContainer)
                            Text(stringResource(when (period.span) {
                                StatsSpan.Week -> Res.string.overview_change_week
                                StatsSpan.Month -> Res.string.overview_change_month
                                else -> Res.string.overview_change_year
                            }, sign + change + "%"), style = MaterialTheme.typography.labelSmall, color = colors.onPrimaryContainer)
                        }
                    }
                }
            }
            if (wide && data.months.any { it.minutes > 0 }) {
                val max = data.months.maxOf { it.minutes }
                Row(Modifier.height(64.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Bottom) {
                    for (point in data.months) Box(Modifier.width(12.dp).fillMaxHeight(point.minutes.toFloat() / max)
                        .background(ink.copy(alpha = .25f), RoundedCornerShape(2.dp)))
                }
            }
        }
    }
}

@Composable
internal fun StatsCategories(data: DashboardData, wide: Boolean, select: (MediaKind) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val count = data.summary.totals
    val columns = when {
        layoutFontScale > 1.35f -> 1
        wide -> 4
        else -> 2
    }
    val order = listOf(MediaKind.GAME, MediaKind.MOVIE, MediaKind.SERIES, MediaKind.MUSIC)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (row in order.chunked(columns)) {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(if (wide) 12.dp else 8.dp)) {
                for (kind in row) {
                    Surface({ select(kind) }, Modifier.weight(1f).fillMaxHeight().testTag("overviewKind-" + kind.name),
                        shape = MaterialTheme.shapes.small, color = colors.surfaceContainerLowest,
                        border = BorderStroke(1.dp, colors.outlineVariant)) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(if (wide) 12.dp else 8.dp)) {
                            Box(Modifier.size(if (wide) 40.dp else 36.dp).background(colors.surfaceContainerLow,
                                MaterialTheme.shapes.small), contentAlignment = Alignment.Center) {
                                StitchIcon(kind.icon, Modifier.size(if (wide) 20.dp else 18.dp))
                            }
                            Column(Modifier.weight(1f)) {
                                Text(kind.label(), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                                val minutes = data.durations[kind] ?: 0L.takeUnless { kind in data.summary.counts }
                                Text(when (kind) {
                                    MediaKind.GAME -> stringResource(Res.string.overview_games, data.games, data.summary.counts[kind] ?: 0)
                                    MediaKind.MOVIE -> stringResource(Res.string.overview_movies, count.films, count.screenings)
                                    MediaKind.SERIES -> stringResource(Res.string.overview_series, count.episodes, count.rewatches)
                                    MediaKind.MUSIC -> stringResource(Res.string.overview_music, count.albums, count.songs)
                                }, style = if (wide) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleSmall)
                                Text(mediaDuration(minutes), style = MaterialTheme.typography.labelMedium,
                                    fontFamily = FontFamily.Monospace, color = colors.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun StatsPanel(title: String, modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    val compact = LocalShellCompact.current
    val padding = if (compact) 12.dp else 16.dp
    Column(modifier.background(colors.surfaceContainerLowest, MaterialTheme.shapes.small)
        .border(1.dp, colors.outlineVariant, MaterialTheme.shapes.small).padding(padding),
        verticalArrangement = Arrangement.spacedBy(padding)) {
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        content()
    }
}

@Composable
private fun WorkImage(item: StatsWork, width: Int) {
    val artwork = Modifier.width(width.dp).height((width * 1.36f).dp).clip(RoundedCornerShape(4.dp))
    val hit = item.hit
    if (hit.kind == MediaKind.MUSIC && hit.id.startsWith("album:")) ArtworkFallback(hit.kind, hit.title, artwork)
    else MediaArtwork(MediaRef(hit.kind, hit.id), hit.title, artwork)
}

@Composable
internal fun StatsFavorites(period: ActivityPeriod, data: DashboardData, modifier: Modifier, open: (MediaHit) -> Unit, stacked: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val compact = LocalShellCompact.current
    val title = stringResource(when (period.span) {
        StatsSpan.Month -> Res.string.overview_fav_month
        StatsSpan.Week -> Res.string.overview_fav_week
        StatsSpan.Year -> Res.string.overview_fav_year
        StatsSpan.All -> Res.string.overview_favorites
    })
    val timed = data.favorites.any { it.minutes > 0L }
    val shape = MaterialTheme.shapes.small
    val border = BorderStroke(1.dp, colors.outlineVariant)
    Column(modifier.background(colors.surfaceContainerLow, shape).border(border, shape).padding(if (compact) 12.dp else 16.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(shape = RoundedCornerShape(6.dp), color = colors.surfaceContainerLowest, border = border) {
                StitchIcon(Glyph.Crown, Modifier.padding(5.dp).size(if (compact) 16.dp else 18.dp))
            }
            Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold)
            if (data.favorites.isNotEmpty()) {
                Surface(shape = RoundedCornerShape(50), color = colors.surfaceContainerLowest, border = border) {
                    Text(stringResource(if (timed) Res.string.overview_top_time else Res.string.overview_top_count),
                        Modifier.padding(horizontal = 10.dp, vertical = 4.dp), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        if (data.favorites.isEmpty()) Text(stringResource(Res.string.overview_favorite_hint),
            style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        else {
            // The calendar row measures intrinsic height. Explicit rows keep both cards visible.
            val columns = if (stacked || layoutFontScale > 1.2f) 1 else 2
            for (group in data.favorites.withIndex().toList().chunked(columns)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp)) {
                    for ((index, item) in group) {
                        RankedFavorite(item, index + 1, timed, Modifier.weight(1f)) { open(item.hit) }
                    }
                }
            }
        }
    }
}

@Composable
private fun RankedFavorite(item: StatsWork, rank: Int, timed: Boolean, modifier: Modifier, open: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val compact = LocalShellCompact.current
    val platform = item.hit.subtitle.takeIf { item.hit.kind == MediaKind.GAME && it.isNotBlank() }
    Surface(open, modifier.testTag("overviewFavorite-" + item.hit.id),
        shape = MaterialTheme.shapes.small, color = colors.surfaceContainerLowest,
        border = BorderStroke(1.dp, colors.outlineVariant), shadowElevation = 1.dp) {
        Row(Modifier.padding(if (compact) 8.dp else 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 8.dp)) {
            WorkImage(item, if (compact) 48 else 68)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(Res.string.overview_rank, rank),
                    Modifier.background(if (rank == 1) colors.surfaceContainer else colors.surfaceContainerLow,
                        RoundedCornerShape(4.dp)).padding(horizontal = 4.dp, vertical = 2.dp),
                    color = if (rank == 1) colors.onSurface else colors.onSurfaceVariant,
                    fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
                Text(item.hit.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (platform != null) ArchivePlatformLogo(platform.substringBefore(" · "), Modifier.size(14.dp))
                    else StitchIcon(item.hit.kind.icon, Modifier.size(14.dp), colors.onSurfaceVariant)
                    Text(platform ?: item.hit.kind.label(), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                Text(if (timed) mediaDuration(item.minutes.takeIf { it > 0 })
                    else stringResource(Res.string.overview_count, item.count),
                    style = if (compact) MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace)
                        else MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@Composable
internal fun StatsRecent(data: DashboardData, wide: Boolean, drill: (MediaRef?) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(Res.string.overview_recent), Modifier.weight(1f).semantics { heading() },
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            StitchTextButton({ drill(null) }, Modifier.testTag("overviewRecords")) {
                Text(stringResource(Res.string.overview_show))
                StitchIcon(Glyph.ChevronRight, Modifier.size(16.dp))
            }
        }
        if (data.recent.isNotEmpty()) ShelfRows {
            data.recent.forEachIndexed { index, item ->
                if (index > 0) HorizontalDivider()
                Row(Modifier.fillMaxWidth().testTag("overviewRecent-" + item.work.kind.name + "-" + item.work.id)
                    .clickable(role = Role.Button) { drill(item.work) }.padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    WorkImage(item, 36)
                    Column(Modifier.weight(1f)) {
                        val subtitle = if (item.editions.size > 1) stringResource(Res.string.overview_versions, item.editions.size)
                            else item.hit.subtitle
                        Text(listOf(item.hit.title, subtitle).filter { it.isNotBlank() }.joinToString(" · "),
                            style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val unassigned = item.count - item.editions.values.sum()
                        val detail = if (item.editions.isEmpty()) {
                            listOf(stringResource(if (item.hit.kind == MediaKind.GAME) Res.string.overview_sessions
                                else Res.string.overview_count, item.count))
                        } else {
                            item.editions.map { (name, count) -> stringResource(Res.string.overview_edition_count, name, count) } +
                                listOfNotNull(if (unassigned > 0) stringResource(Res.string.overview_edition_count,
                                    stringResource(Res.string.edition_none), unassigned) else null)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (item.hit.kind == MediaKind.GAME && item.hit.subtitle.isNotBlank()) {
                                ArchivePlatformLogo(item.hit.subtitle.substringBefore(" · "), Modifier.size(14.dp))
                            } else StitchIcon(item.hit.kind.icon, Modifier.size(14.dp), colors.onSurfaceVariant)
                            Text((listOf(item.hit.kind.label()) + detail).joinToString(" · "),
                                color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(mediaDuration(item.minutes.takeIf { it > 0 }),
                            style = if (wide) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold, color = if (item.minutes > 0) colors.onSurface else colors.onSurfaceVariant)
                        Text(item.latest?.let { CollectionDate(it) } ?: stringResource(Res.string.unknown_date),
                            style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
