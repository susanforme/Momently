package app.momently

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.momently.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun AppearanceScreen(
    onBack: () -> Unit,
    servers: () -> Unit,
    backup: () -> Unit,
    artwork: app.momently.media.EnrichmentStore? = null,
) {
    val state = checkNotNull(LocalAppearance.current)
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().testTag("appearance")) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            ShellButton(Glyph.Back, stringResource(Res.string.server_up), "appearanceBack", onBack)
            Text(stringResource(Res.string.appearance_title), Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleLarge)
        }
        HorizontalDivider()
        Column(Modifier.align(Alignment.CenterHorizontally).widthIn(max = 896.dp).fillMaxWidth()
            .verticalScroll(rememberScrollState()).padding(horizontal = Gutter, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(28.dp)) {
            SettingsGroup(Res.string.appearance_display) {
                BoxWithConstraints(Modifier.padding(16.dp)) {
                    val scale = LocalDensity.current.fontScale
                    val horizontal = maxWidth.value >= 490 * scale
                    val label = @Composable {
                        Text(stringResource(Res.string.appearance_theme), style = MaterialTheme.typography.labelLarge)
                    }
                    val selector = @Composable {
                        ModePicker(state, stack = maxWidth.value < 238 * scale)
                    }
                    if (horizontal) Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        label()
                        selector()
                    } else Column(verticalArrangement = Arrangement.spacedBy(Gap)) {
                        label()
                        selector()
                    }
                }
                if (state.temporary) Text(stringResource(Res.string.appearance_failed),
                    Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = colors.error)
                HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                Row(
                    Modifier.fillMaxWidth().testTag("reduceMotion")
                        .toggleable(state.reducedMotion, role = Role.Switch, onValueChange = state::changeMotion)
                        .heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(Gap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(Res.string.reduce_motion), Modifier.weight(1f),
                        style = MaterialTheme.typography.labelLarge)
                    Switch(checked = state.reducedMotion, onCheckedChange = null)
                }
                if (!state.reducedMotion && LocalReducedMotion.current) Text(
                    stringResource(Res.string.motion_system),
                    Modifier.testTag("motionSystem").padding(horizontal = 16.dp, vertical = 8.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                )
                if (state.motionTemporary) Text(stringResource(Res.string.motion_temporary),
                    Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = colors.error)
            }
            SettingsGroup(Res.string.appearance_local) {
                SettingsLink(Glyph.Backup, Res.string.appearance_files, Res.string.appearance_files_detail,
                    "appearanceBackup", backup)
                LocalOrganize.current?.let { open ->
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    SettingsLink(Glyph.Library, Res.string.manage_settings, Res.string.manage_settings_hint,
                        "appearanceManage") { open(true) }
                }
            }
            SettingsGroup(Res.string.appearance_sync) {
                SettingsLink(Glyph.Server, Res.string.server_action, Res.string.appearance_servers_detail,
                    "appearanceServers", servers)
            }
            SettingsGroup(Res.string.language_title) {
                LanguageSettings(state)
            }
            if (artwork != null) SettingsGroup(Res.string.art_storage) {
                ArtworkSettings(artwork)
            }
        }
    }
}

@Composable
private fun ModePicker(state: AppearanceState, stack: Boolean) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    Column(Modifier.clip(PanelShape).background(colors.surfaceContainerLow).selectableGroup().padding(3.dp)) {
        val option = @Composable { mode: AppearanceMode, modifier: Modifier ->
            val active = mode == state.mode
            val text = stringResource(when (mode) {
                AppearanceMode.System -> Res.string.appearance_system
                AppearanceMode.Light -> Res.string.appearance_light
                AppearanceMode.Dark -> Res.string.appearance_dark
            })
            val ink = if (active) colors.onSurface else colors.onSurfaceVariant
            Row(modifier.heightIn(min = 48.dp).testTag("appearance-" + mode.key)
                .clip(shape).background(if (active) colors.surfaceContainerLowest else colors.surfaceContainerLow)
                .selectable(active, role = Role.RadioButton, onClick = { state.select(mode) })
                .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically) {
                if (stack || !LocalShellCompact.current) StitchIcon(mode.icon, Modifier.size(17.dp), ink)
                Text(text, color = ink, style = MaterialTheme.typography.labelLarge)
            }
        }
        if (stack) AppearanceMode.entries.forEach { option(it, Modifier.fillMaxWidth()) }
        else Row {
            AppearanceMode.entries.forEach { option(it, if (LocalShellCompact.current) Modifier.weight(1f) else Modifier) }
        }
    }
}

@Composable
private fun SettingsGroup(title: StringResource, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(title), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        SettingsPanel(Modifier.fillMaxWidth()) {
            Column(content = content)
        }
    }
}

@Composable
private fun SettingsLink(icon: Glyph, title: StringResource, detail: StringResource, tag: String, open: () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth().testTag(tag).clickable(role = Role.Button, onClick = open).padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(Gap), verticalAlignment = Alignment.CenterVertically) {
        StitchIcon(icon)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.labelLarge)
            Text(stringResource(detail), color = muted, style = MaterialTheme.typography.bodySmall)
        }
        StitchIcon(Glyph.ChevronRight, tint = muted)
    }
}
