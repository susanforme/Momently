package app.momently

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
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
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.flow.catch
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun SourceTabs(
    manager: ServerManager, selected: ServerProfile?, enabled: Boolean, choose: (ServerProfile?) -> Unit,
) {
    val profiles by remember(manager) { manager.profiles.catch { emit(emptyList()) } }.collectAsState(emptyList())
    val colors = MaterialTheme.colorScheme
    Row(Modifier.horizontalScroll(rememberScrollState()).selectableGroup()
        .background(colors.surfaceContainerLow, PanelShape).padding(3.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        for (profile in profiles + listOf(null)) {
            val active = profile?.id == selected?.id
            val sameName = profile != null && profiles.count { it.kind == profile.kind && it.name == profile.name } > 1
            val label = if (profile == null) stringResource(Res.string.stitch_settings_sources)
                else profile.kind.label + " · " + profile.name + if (sameName) " · " + profile.username else ""
            Text(label, Modifier.testTag("sourceTab-" + (profile?.id ?: "providers"))
                .clip(MaterialTheme.shapes.small)
                .background(if (active) colors.surfaceContainerLowest else colors.surfaceContainerLow)
                .selectable(active, enabled, Role.Tab) { if (!active) choose(profile) }
                .padding(horizontal = 12.dp, vertical = 9.dp),
                color = if (active) colors.onSurface else colors.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium)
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
        fun field(title: String, value: String) {
            BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
                val label = @Composable { modifier: Modifier ->
                    Text(title, modifier, style = MaterialTheme.typography.labelLarge)
                }
                val content = @Composable {
                    Text(value, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                }
                if (maxWidth < 400.dp * layoutFontScale) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    label(Modifier)
                    content()
                } else Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    label(Modifier.width(140.dp))
                    content()
                }
            }
        }
        field(stringResource(Res.string.server_name), profile.kind.label + " · " + profile.name)
        HorizontalDivider()
        field(stringResource(Res.string.server_address), profile.baseUrl)
        HorizontalDivider()
        field(stringResource(Res.string.server_username), profile.username)
    }
}
