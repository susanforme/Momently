package app.momently

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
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
) {
    val state = checkNotNull(LocalAppearance.current)
    val home = LocalSettingsHome.current
    val compact = LocalShellCompact.current
    val inset = if (compact) 16.dp else 24.dp
    fun openBackup(shortcut: BackupShortcut?) {
        home?.backupShortcut = shortcut
        backup()
    }
    fun openSources(shortcut: SourceShortcut?) {
        home?.sourceShortcut = shortcut
        servers()
    }
    Column(Modifier.fillMaxSize().testTag("appearance").background(MaterialTheme.colorScheme.surfaceContainerLowest)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = inset, vertical = if (compact) 6.dp else 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            val back = stringResource(Res.string.server_up)
            Text(stringResource(Res.string.appearance_title), Modifier.weight(1f).testTag("appearanceBack")
                .semantics { heading() }.clickable(onClickLabel = back, onClick = onBack),
                style = if (compact) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge)
            CompactDetailSearch()
            SettingsAction(stringResource(if (compact) Res.string.stitch_settings_backup else Res.string.stitch_settings_backup_now),
                "appearanceQuickBackup", Glyph.Backup) { openBackup(BackupShortcut.Export) }
        }
        HorizontalDivider()
        Column(Modifier.widthIn(max = 768.dp).fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(start = inset, end = inset, top = inset, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp)) {
            LocalDeviceSettings.current?.UpdateNotice()
            SettingsSection(Res.string.stitch_settings_display) {
                LanguageSettings(state)
                HorizontalDivider()
                DisplayPreferences(state)
            }
            SettingsSection(Res.string.appearance_local) {
                home?.backup?.vault?.let { vault ->
                    SnapshotLink(vault) { openBackup(BackupShortcut.Versions) }
                    HorizontalDivider()
                }
                SettingsEntry(stringResource(Res.string.appearance_files), "appearanceBackup", glyph = Glyph.Backup) {
                    openBackup(null)
                }
                if (home != null) {
                    HorizontalDivider()
                    if (compact) {
                        SettingsEntry(stringResource(Res.string.stitch_settings_import_mobile), "settingsOpen") {
                            openBackup(BackupShortcut.Open)
                        }
                        HorizontalDivider()
                    }
                    FlowRow(Modifier.fillMaxWidth().padding(horizontal = if (compact) 14.dp else 16.dp,
                        vertical = if (compact) 6.dp else 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(if (compact) Res.string.stitch_settings_export_mobile else Res.string.stitch_settings_archive),
                            Modifier.weight(1f).widthIn(min = 100.dp).align(Alignment.CenterVertically),
                            style = MaterialTheme.typography.labelLarge)
                        if (!compact) SettingsAction(stringResource(Res.string.stitch_settings_import), "settingsOpen") {
                            openBackup(BackupShortcut.Open)
                        }
                        SettingsAction(if (compact) "JSON" else stringResource(Res.string.backup_export), "settingsExport") {
                            openBackup(BackupShortcut.Export)
                        }
                        SettingsAction(if (compact) "CSV" else stringResource(Res.string.csv_export), "settingsCsv") {
                            openBackup(BackupShortcut.Csv)
                        }
                    }
                }
                LocalOrganize.current?.let { open ->
                    HorizontalDivider()
                    SettingsEntry(stringResource(Res.string.manage_settings), "appearanceManage", glyph = Glyph.Library) { open(true) }
                }
            }
            SettingsSection(Res.string.appearance_sync, action = {
                SettingsAction(stringResource(if (compact) Res.string.stitch_settings_add else Res.string.stitch_settings_server_add),
                    "appearanceAddServer", Glyph.Plus) { openSources(SourceShortcut.Add) }
            }) {
                if (home != null) {
                    SettingsEntry(stringResource(Res.string.stitch_settings_sources), "appearanceProviders",
                        "TMDB · Wikidata · TVmaze · FreeToGame · MusicBrainz", Glyph.Info) { openSources(SourceShortcut.Providers) }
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
                }
                SettingsEntry(stringResource(Res.string.stitch_settings_source_settings), "appearanceServers",
                    stringResource(Res.string.appearance_servers_detail), Glyph.Server) { openSources(null) }
            }
            if (artwork != null) SettingsSection(Res.string.stitch_settings_storage) { ArtworkSettings(artwork) }
            LocalDeviceSettings.current?.DirectorySettings()
        }
    }
}

@Composable
private fun SnapshotLink(vault: BackupVault, open: () -> Unit) {
    val schedule by produceState<VaultSchedule?>(null, vault) {
        try {
            value = vault.status()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Neither an enabled plan nor a disabled one can be inferred from an unavailable vault.
        }
    }
    val caption = schedule?.let {
        when {
            it.failed -> stringResource(Res.string.vault_last_failed)
            it.hours > 0 -> stringResource(Res.string.vault_active, it.hours)
            else -> stringResource(Res.string.stitch_settings_snapshot_off)
        }
    }
    SettingsEntry(stringResource(Res.string.stitch_settings_snapshot), "appearanceVault", caption, Glyph.Clock, click = open)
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
