package app.momently

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun AppearanceScreen(
    onBack: () -> Unit,
    servers: () -> Unit,
    backup: () -> Unit,
    artwork: EnrichmentStore? = null,
    management: LibraryManagement? = null,
) {
    val state = checkNotNull(LocalAppearance.current)
    val organize = LocalOrganize.current
    val home = LocalSettingsHome.current
    val compact = LocalShellCompact.current
    val inset = if (compact) 16.dp else 24.dp
    fun openBackup(quick: Boolean = false) {
        home?.quickBackup = quick
        backup()
    }
    fun openSources(shortcut: SourceShortcut?) {
        home?.sourceShortcut = shortcut
        servers()
    }
    Column(Modifier.fillMaxSize().testTag("appearance").background(MaterialTheme.colorScheme.surfaceContainerLowest)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = inset, vertical = if (compact) 12.dp else 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (compact) {
                val back = stringResource(Res.string.server_up)
                IconButton(onBack, Modifier.testTag("appearanceBack").semantics { contentDescription = back }) {
                    StitchIcon(Glyph.Back)
                }
            }
            Text(stringResource(Res.string.appearance_title), Modifier.weight(1f).testTag("appearanceTitle")
                .semantics { heading() },
                style = if (compact) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge)
            SettingsAction(stringResource(if (compact) Res.string.stitch_settings_backup else Res.string.stitch_settings_backup_now),
                "appearanceQuickBackup", Glyph.Backup, condensed = true) { openBackup(quick = true) }
        }
        HorizontalDivider()
        Column(Modifier.widthIn(max = DesktopSettingsMaxWidth).fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(start = inset, end = inset, top = inset, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp)) {
            LocalDeviceSettings.current?.UpdateNotice()
            SettingsSection(Res.string.stitch_settings_display) {
                LanguageSettings(state)
                HorizontalDivider()
                RecordPreferences(enabled = true)
            }
            SettingsSection(Res.string.appearance_local) {
                if (!compact && home != null) ArchiveLocation(home.backup)
                BackupManagementRow(compact) { openBackup() }
            }
            if (home != null) SettingsSection(Res.string.home_sources_title, action = {
                if (compact) Text("+ " + stringResource(Res.string.stitch_settings_add),
                    Modifier.testTag("appearanceAddServer").clickable(role = Role.Button) { openSources(SourceShortcut.Add) },
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary)
                else SettingsAction(stringResource(Res.string.stitch_settings_server_add),
                    "appearanceAddServer", Glyph.Plus) { openSources(SourceShortcut.Add) }
            }) {
                ProviderLink(compact) { openSources(SourceShortcut.Providers) }
                val accounts by remember(home) {
                    home.servers.profiles.catch { emit(emptyList()) }
                }.collectAsState(emptyList())
                val active by remember(home) {
                    home.servers.connected.catch { emit(emptySet()) }
                }.collectAsState(emptySet())
                accounts.forEach { profile ->
                    key(profile.id) {
                        HorizontalDivider()
                        SourceSummary(home.servers, profile, profile.id in active, onClick = {
                            openSources(SourceShortcut.Settings(profile))
                        }, onReview = { openSources(SourceShortcut.Review(profile)) })
                    }
                }
                HorizontalDivider()
                HomeSyncLogs(home.servers, accounts, compact) { openSources(SourceShortcut.Settings(it)) }
            }
            if (artwork != null) SettingsMaintenance(compact, artwork, management) { organize?.invoke(true) }
            SettingsSection(Res.string.appearance_display) { DisplayPreferences(state) }
            SettingsSection(Res.string.home_more) {
                if (organize != null) {
                    SettingsEntry(stringResource(Res.string.manage_settings), "appearanceManage", glyph = Glyph.Library) {
                        organize(true)
                    }
                    HorizontalDivider()
                }
                SettingsEntry(stringResource(Res.string.stitch_settings_source_settings), "appearanceServers",
                    stringResource(Res.string.appearance_servers_detail), Glyph.Server) { openSources(null) }
            }
            LocalDeviceSettings.current?.DirectorySettings()
        }
    }
}

@Composable
private fun BackupManagementRow(compact: Boolean, open: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val label = stringResource(Res.string.appearance_files)
    val action = Modifier.testTag("appearanceBackup").pointerHoverIcon(PointerIcon.Hand)
        .clickable(role = Role.Button, onClick = open)
    Row(Modifier.fillMaxWidth().then(if (compact) action else Modifier)
        .padding(horizontal = if (compact) 14.dp else 16.dp, vertical = if (compact) 12.dp else 14.dp),
        horizontalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.labelLarge)
            Text(stringResource(if (compact) Res.string.appearance_files_mobile else Res.string.appearance_files_detail),
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (compact) StitchIcon(Glyph.ChevronRight, Modifier.size(18.dp), colors.onSurfaceVariant)
        else Row(Modifier.clip(PanelShape).border(1.dp, colors.outlineVariant, PanelShape)
            .then(action).semantics { contentDescription = label }.heightIn(min = 32.dp)
            .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(Res.string.appearance_files_manage), style = MaterialTheme.typography.labelMedium)
            StitchIcon(Glyph.ChevronRight, Modifier.size(16.dp), colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun DisplayPreferences(state: AppearanceState) {
    val colors = MaterialTheme.colorScheme
    val compact = LocalShellCompact.current
    val modes = AppearanceMode.entries.map {
        "appearance-" + it.key to stringResource(when (it) {
            AppearanceMode.Light -> Res.string.appearance_light
            AppearanceMode.Dark -> Res.string.appearance_dark
            AppearanceMode.System -> if (compact) Res.string.stitch_settings_system else Res.string.appearance_system
        })
    }
    SettingsSegments(stringResource(Res.string.appearance_theme), modes, "appearance-" + state.mode.key) { key ->
        state.select(AppearanceMode.entries.first { "appearance-" + it.key == key })
    }
    if (state.temporary) Text(stringResource(Res.string.appearance_failed),
        Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = colors.error)
    HorizontalDivider()
    val palettes = ThemePalette.entries.map { palette ->
        "palette" + palette.name to stringResource(when (palette) {
            ThemePalette.Stitch -> Res.string.theme_palette_stitch
            ThemePalette.Sakura -> Res.string.theme_palette_sakura
        })
    }
    SettingsSegments(stringResource(Res.string.theme_palette_title), palettes, "palette" + state.palette.name) { id ->
        state.selectPalette(ThemePalette.entries.first { "palette" + it.name == id })
    }
    if (state.paletteTemporary) Text(stringResource(Res.string.theme_palette_temporary),
        Modifier.testTag("paletteTemporary").padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite },
        color = colors.error, style = MaterialTheme.typography.bodySmall)
    HorizontalDivider()
    Row(Modifier.fillMaxWidth().testTag("reduceMotion")
        .toggleable(state.reducedMotion, role = Role.Switch, onValueChange = state::changeMotion)
        .heightIn(min = 48.dp).padding(horizontal = if (compact) 14.dp else 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(Gap), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(Res.string.reduce_motion), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
        Box(Modifier.size(44.dp, 24.dp)
            .background(if (state.reducedMotion) colors.primary else colors.surfaceContainerHighest, CircleShape)
            .padding(4.dp), contentAlignment = if (state.reducedMotion) Alignment.CenterEnd else Alignment.CenterStart) {
            Spacer(Modifier.size(16.dp).background(if (state.reducedMotion) colors.onPrimary else colors.onSurfaceVariant, CircleShape))
        }
    }
    if (!state.reducedMotion && LocalReducedMotion.current) Text(stringResource(Res.string.motion_system),
        Modifier.testTag("motionSystem").padding(horizontal = 16.dp, vertical = 8.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    if (state.motionTemporary) Text(stringResource(Res.string.motion_temporary),
        Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = colors.error)
    FontSettings()
}

@Composable
private fun ProviderLink(compact: Boolean, open: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val row = if (compact) Modifier.testTag("appearanceProviders").clickable(role = Role.Button, onClick = open)
        else Modifier
    Row(Modifier.fillMaxWidth().then(row).padding(horizontal = if (compact) 14.dp else 16.dp,
        vertical = if (compact) 12.dp else 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (!compact) Box(Modifier.size(36.dp).background(colors.surfaceContainerLow, PanelShape),
            contentAlignment = Alignment.Center) { StitchIcon(Glyph.Grid, Modifier.size(20.dp)) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(Res.string.stitch_settings_sources), style = MaterialTheme.typography.labelLarge)
            val data = LocalAppearance.current?.data
            val names = MediaKind.entries.flatMap { data?.get(it).orEmpty() }.distinct().joinToString(" · ") { it.label }
            Text(names.ifEmpty { stringResource(Res.string.data_local) },
                style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant,
                fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (compact) StitchIcon(Glyph.ChevronRight, Modifier.size(18.dp), colors.onSurfaceVariant)
        else SettingsAction(stringResource(Res.string.home_provider_configure), "appearanceProviders", click = open)
    }
}

@Composable
private fun HomeSyncLogs(
    manager: ServerManager, accounts: List<ServerProfile>, compact: Boolean, configure: (ServerProfile) -> Unit,
) {
    var expanded by remember(accounts) { mutableStateOf(false) }
    val label = stringResource(Res.string.stitch_settings_source_logs)
    if (compact) SettingsEntry(label, "appearanceLogs") { expanded = !expanded }
    else Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(Res.string.stitch_settings_source_checks), style = MaterialTheme.typography.labelLarge)
            Text(stringResource(Res.string.stitch_settings_source_by_account), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SettingsAction(label, "appearanceLogs") { expanded = !expanded }
    }
    if (!expanded) return
    Column(Modifier.fillMaxWidth().padding(16.dp).testTag("homeLogs"),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (accounts.isEmpty()) Text(stringResource(Res.string.settings_empty), style = MaterialTheme.typography.bodySmall)
        accounts.forEach { profile ->
            key(profile.id) {
                val reports by produceState<Result<SyncStatus>?>(null, manager, profile) {
                    value = try { Result.success(manager.status(profile)) }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (e: Exception) { Result.failure(e) }
                }
                SettingsEntry(profile.kind.label + " · " + profile.name, "homeSchedule-" + profile.id,
                    stringResource(Res.string.stitch_settings_source_policy)) { configure(profile) }
                val history = reports?.getOrNull()?.history
                when {
                    reports == null -> BusyBar(Modifier.fillMaxWidth())
                    history == null -> Text(stringResource(Res.string.settings_error), color = MaterialTheme.colorScheme.error)
                    history.isEmpty() -> Text(stringResource(Res.string.settings_empty))
                    else -> history.sortedByDescending { it.at }.take(10).forEachIndexed { index, report ->
                        ReportCard(report, "homeLog-" + profile.id + "-" + index)
                    }
                }
            }
        }
    }
}
