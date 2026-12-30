package app.momently

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.momently.media.*
import app.momently.resources.*
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.stringResource

internal val ServerKind.label get() = if (this == ServerKind.EMBY) "Emby" else "Jellyfin"

@Composable
internal fun SourceSummary(
    manager: ServerManager, profile: ServerProfile, active: Boolean, enabled: Boolean = true,
    onClick: () -> Unit, onReview: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val compact = LocalShellCompact.current
    val status by produceState<SyncStatus?>(null, manager, profile, active) {
        value = try {
            manager.status(profile)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }
    val pending = status?.unresolved ?: 0L
    val last = status?.history?.maxByOrNull { it.at }?.at?.let {
        val date = Instant.fromEpochMilliseconds(it).toLocalDateTime(TimeZone.currentSystemDefault())
        stringResource(Res.string.stitch_settings_check_status, date.date.toString() + " " + date.time.toString().take(5))
    }
    Row(Modifier.fillMaxWidth().testTag("source-" + profile.id)
        .clickable(enabled, role = Role.Button, onClick = onClick)
        .padding(horizontal = if (compact) 14.dp else 16.dp, vertical = if (compact) 12.dp else 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (!compact) Box(Modifier.size(36.dp).background(
            if (pending > 0) colors.secondaryContainer else colors.surfaceContainerLow, PanelShape),
            contentAlignment = Alignment.Center) {
            StitchIcon(if (pending > 0) Glyph.Info else Glyph.Server,
                Modifier.size(20.dp), if (pending > 0) colors.onSecondaryContainer else colors.onSurface)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(profile.kind.label + " · " + profile.name, style = MaterialTheme.typography.labelLarge)
                Surface(shape = CircleShape,
                    color = if (pending > 0) colors.secondaryContainer else colors.surfaceContainerLow) {
                    val state = if (pending > 0) stringResource(Res.string.stitch_settings_review_count, pending)
                        else stringResource(if (active) Res.string.server_active else Res.string.server_inactive)
                    Text(state, Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (pending > 0) colors.onSecondaryContainer else colors.onSurfaceVariant)
                }
            }
            Text(listOfNotNull(profile.username, profile.baseUrl.substringAfter("://"), last).joinToString(" · "),
                style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace,
                maxLines = if (compact) 2 else 1, overflow = TextOverflow.Ellipsis, color = colors.onSurfaceVariant)
        }
        if (trailing != null) trailing()
        else if (onReview == null) StitchIcon(Glyph.ChevronRight, Modifier.size(18.dp), colors.onSurfaceVariant)
        else SettingsAction(stringResource(if (!compact && pending == 0L) Res.string.home_check_now
            else Res.string.stitch_settings_review), "sourceReview-" + profile.id,
            enabled = enabled, click = onReview)
    }
}

@Composable
internal fun ProviderOverview() {
    val colors = MaterialTheme.colorScheme
    SettingsSection(Res.string.stitch_settings_sources) {
        @Composable
        fun catalog(title: String, sources: String) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = MaterialTheme.typography.labelLarge)
                Text(sources, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }
        catalog(stringResource(Res.string.stitch_settings_source_film), "TMDB · TVmaze · Wikidata")
        HorizontalDivider()
        catalog(stringResource(Res.string.stitch_settings_source_games), "FreeToGame · Wikidata · Steam · IGDB · SteamGridDB")
        HorizontalDivider()
        catalog(stringResource(Res.string.stitch_settings_source_music), "MusicBrainz · Cover Art Archive · Wikidata")
    }
    Text(stringResource(Res.string.stitch_settings_source_providers_info), style = MaterialTheme.typography.bodySmall,
        color = colors.onSurfaceVariant)
}
