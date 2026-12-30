package app.momently

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontFamily
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.flow.catch
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun SourceTabs(
    manager: ServerManager, selected: ServerProfile?, enabled: Boolean, choose: (ServerProfile?) -> Unit,
) {
    val profiles by remember(manager) { manager.profiles.catch { emit(emptyList()) } }.collectAsState(emptyList())
    val connected by remember(manager) { manager.connected.catch { emit(emptySet()) } }.collectAsState(emptySet())
    val compact = LocalShellCompact.current
    val colors = MaterialTheme.colorScheme
    FlowRow(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (profile in profiles + listOf(null)) {
            val active = profile?.id == selected?.id
            val sameName = profile != null && profiles.count { it.kind == profile.kind && it.name == profile.name } > 1
            val label = if (profile == null) stringResource(if (compact) Res.string.stitch_settings_sources else Res.string.home_provider_title)
                else profile.kind.label + " · " + profile.name + if (sameName) " · " + profile.username else ""
            Row(Modifier.testTag("sourceTab-" + (profile?.id ?: "providers"))
                .clip(CircleShape)
                .background(if (active) colors.primary else colors.surfaceContainerLow)
                .selectable(active, enabled, Role.Tab) { if (!active) choose(profile) }
                .heightIn(min = if (compact) 44.dp else 32.dp).padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val ink = if (active) colors.onPrimary else colors.onSurfaceVariant
                SourceIcon(profile?.kind?.mark ?: SourceMark.Database, 16.dp, ink)
                Text(label, Modifier.weight(1f, fill = false), color = ink, style = MaterialTheme.typography.labelMedium)
                if (profile != null && profile.id !in connected) {
                    Spacer(Modifier.size(8.dp).background(if (active) colors.onPrimary else colors.outline, CircleShape))
                }
            }
        }
    }
}

@Composable
internal fun ConnectionDetails(profile: ServerProfile, online: Boolean) {
    val colors = MaterialTheme.colorScheme
    SettingsSection(Res.string.stitch_settings_source_config, action = {
        Surface(shape = MaterialTheme.shapes.small, color = colors.surfaceContainerLow) {
            Text(stringResource(if (online) Res.string.server_active else Res.string.server_inactive),
                Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
        }
    }) {
        @Composable
        fun field(title: String, value: String, address: Boolean = false) {
            BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
                val label = @Composable { modifier: Modifier ->
                    Text(title, modifier, style = MaterialTheme.typography.labelLarge)
                }
                val content = @Composable {
                    androidx.compose.foundation.text.selection.SelectionContainer {
                        Text(value, Modifier.fillMaxWidth().background(colors.surfaceContainerLow, PanelShape)
                            .padding(horizontal = 12.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium,
                            fontFamily = if (address) FontFamily.Monospace else null, color = colors.onSurface)
                    }
                }
                if (maxWidth < 400.dp * layoutFontScale) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    label(Modifier)
                    content()
                } else Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    label(Modifier.width(140.dp))
                    content()
                }
            }
        }
        field(stringResource(Res.string.server_name), profile.kind.label + " · " + profile.name)
        HorizontalDivider()
        field(stringResource(Res.string.server_address), profile.baseUrl, address = true)
        HorizontalDivider()
        field(stringResource(Res.string.server_username), profile.username)
    }
}
