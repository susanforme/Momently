package app.momently

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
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
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToLong

@Composable
internal fun displayDuration(minutes: Long, short: Boolean = false): String {
    if (minutes == 0L) return "—"
    if (minutes < 6) return stringResource(Res.string.overview_minutes, minutes.toString())
    val tenths = (minutes / 6.0).roundToLong()
    val text = "${tenths / 10}.${tenths % 10}"
    return if (short) "$text h" else stringResource(Res.string.overview_hours, text)
}

@Composable
internal fun StatsHero(period: ActivityPeriod, data: DashboardData, wide: Boolean, onClick: () -> Unit) {
    val ink = MaterialTheme.colorScheme.onPrimary
    Surface(onClick, Modifier.fillMaxWidth().testTag("overviewHero"), shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.primary, contentColor = ink) {
        Row(Modifier.padding(if (wide) 24.dp else 16.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(when {
                    period.undated -> Res.string.overview_hero_undated
                    period.week != null -> Res.string.overview_hero_week
                    period.month != null -> Res.string.overview_hero_month
                    period.year != null -> Res.string.overview_hero_year
                    else -> Res.string.overview_hero_all
                }), style = MaterialTheme.typography.bodyMedium, color = ink.copy(alpha = .8f))
                FlowRow(Modifier.fillMaxWidth(),
                    horizontalArrangement = if (wide) Arrangement.spacedBy(16.dp) else Arrangement.SpaceBetween,
                    itemVerticalAlignment = Alignment.CenterVertically) {
                    Text(if (data.total == 0L) stringResource(Res.string.overview_no_time) else displayDuration(data.total),
                        style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                    data.comparison?.let { change ->
                        val sign = if (change > 0) "+" else ""
                        Text(stringResource(when (period.span) {
                            StatsSpan.Week -> Res.string.overview_change_week
                            StatsSpan.Month -> Res.string.overview_change_month
                            else -> Res.string.overview_change_year
                        }, sign + change + "%"), Modifier.background(ink.copy(alpha = .12f), RoundedCornerShape(50))
                            .padding(horizontal = 10.dp, vertical = 4.dp), style = MaterialTheme.typography.labelSmall)
                    }
                }
                val notes = listOfNotNull(
                    if (data.total > data.summary.minutes) stringResource(Res.string.overview_estimate) else null,
                    if (data.unknownCount > 0) stringResource(Res.string.overview_omitted, data.unknownCount) else null,
                )
                if (notes.isNotEmpty()) Text(notes.joinToString(" "), style = MaterialTheme.typography.bodySmall, color = ink.copy(alpha = .8f))
            }
            if (wide && data.months.any { it.count > 0 }) {
                val max = data.months.maxOf { it.count }
                Row(Modifier.height(64.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Bottom) {
                    for (point in data.months) Box(Modifier.width(12.dp).fillMaxHeight(point.count.toFloat() / max)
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
                        shape = RoundedCornerShape(8.dp), color = colors.surfaceContainerLowest,
                        border = BorderStroke(1.dp, colors.outlineVariant)) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(if (wide) 12.dp else 8.dp)) {
                            Box(Modifier.size(if (wide) 40.dp else 36.dp).background(colors.surfaceContainerLow,
                                RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                                StitchIcon(kind.icon, Modifier.size(if (wide) 20.dp else 18.dp))
                            }
                            Column(Modifier.weight(1f)) {
                                Text(kind.label(), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                                Text(when (kind) {
                                    MediaKind.GAME -> stringResource(Res.string.overview_games, data.games, data.summary.counts[kind] ?: 0)
                                    MediaKind.MOVIE -> stringResource(Res.string.overview_movies, count.films, count.screenings)
                                    MediaKind.SERIES -> stringResource(Res.string.overview_series, count.episodes, count.rewatches)
                                    MediaKind.MUSIC -> stringResource(Res.string.overview_music, count.albums, count.songs)
                                }, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text(displayDuration(data.durations[kind] ?: 0), style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant, fontFamily = FontFamily.Monospace)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun StatsPanel(title: String, modifier: Modifier, star: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.border(1.dp, colors.outlineVariant, RoundedCornerShape(8.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (star) StitchIcon(Glyph.Star, Modifier.size(18.dp), colors.secondary)
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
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
internal fun StatsFavorites(period: ActivityPeriod, data: DashboardData, modifier: Modifier, open: (MediaHit) -> Unit) {
    StatsPanel(stringResource(when (period.span) {
        StatsSpan.Month -> Res.string.overview_fav_month
        StatsSpan.Week -> Res.string.overview_fav_week
        StatsSpan.Year -> Res.string.overview_fav_year
        StatsSpan.All -> Res.string.overview_favorites
    }), modifier, star = true) {
        if (data.favorites.isEmpty()) Text(stringResource(Res.string.overview_favorite_hint),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(Modifier.fillMaxWidth(), maxItemsInEachRow = if (layoutFontScale > 1.25f) 1 else 2,
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (item in data.favorites) {
                Row(Modifier.weight(1f).testTag("overviewFavorite-" + item.hit.id)
                    .clickable(role = Role.Button) { open(item.hit) }.padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WorkImage(item, if (LocalShellCompact.current) 44 else 52)
                    Column(Modifier.weight(1f)) {
                        Text(item.hit.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                        Text(item.hit.kind.label(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(if (item.minutes > 0) displayDuration(item.minutes, true) else stringResource(Res.string.overview_count, item.count),
                            style = MaterialTheme.typography.labelMedium)
                    }
                }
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
            TextButton({ drill(null) }, Modifier.testTag("overviewRecords")) {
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
                        Text((listOf(item.hit.kind.label()) + detail).joinToString(" · "),
                            color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                    Text(if (item.minutes > 0L) displayDuration(item.minutes, !wide)
                        else item.latest?.toString() ?: stringResource(Res.string.unknown_date),
                        style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}
