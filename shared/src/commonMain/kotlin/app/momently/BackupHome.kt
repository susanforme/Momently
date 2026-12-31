package app.momently

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.momently.resources.*
import org.jetbrains.compose.resources.StringResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import app.momently.media.BackupVault
import app.momently.media.VaultSchedule
import org.jetbrains.compose.resources.stringResource

internal class BackupActions(
    val scheduler: BackupVault?,
    val openStorage: (() -> Unit)?,
    val back: () -> Unit,
    val vault: (() -> Unit)?,
    val artwork: (Boolean) -> Unit,
    val protect: ((Boolean) -> Unit)?,
    val export: () -> Unit,
    val choose: () -> Unit,
    val open: () -> Unit,
    val workbook: () -> Unit,
    val csv: () -> Unit,
    val archive: (() -> Unit)?,
    val restoreArchive: (() -> Unit)?,
)

@Composable
internal fun BackupHome(
    modifier: Modifier, scroll: ScrollState, actions: BackupActions, back: FocusRequester, choose: FocusRequester,
    artwork: Boolean, encrypted: Boolean, idle: Boolean, message: StringResource?, error: Boolean,
    completed: Boolean, busy: Boolean, storage: Boolean, restoreStorageFocus: FocusRequester,
) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(modifier.background(colors.surfaceContainerLowest)) {
        val compact = LocalShellCompact.current || maxWidth < 600.dp
        val sticky = compact && maxHeight >= 320.dp * layoutFontScale
        val vault = actions.vault
        val scheduler = actions.scheduler
        var revision by remember(scheduler) { mutableIntStateOf(0) }
        val schedule by produceState<Result<VaultSchedule>?>(null, scheduler, revision) {
            if (scheduler == null) return@produceState
            while (true) {
                value = try { Result.success(scheduler.status()) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (error: Exception) { Result.failure(error) }
                delay(60_000)
            }
        }
        val automatic = @Composable {
            if (scheduler != null) {
                AutomaticBackup(scheduler, schedule, compact, idle) { revision++ }
            }
        }
        val header = @Composable {
            SettingsDetailHeader(
                stringResource(if (storage) Res.string.storage_title else Res.string.backup_title),
                stringResource(if (storage) Res.string.server_up else Res.string.backup_back),
                actions.back, Modifier.focusRequester(back)
                    .then(if (compact || actions.openStorage == null) Modifier.focusRequester(restoreStorageFocus) else Modifier)
                    .testTag("backupBack"), idle,
                action = if (compact || storage || vault == null) null else ({
                    BackupPill(Res.string.vault_open, "backupVault", idle, vault, icon = BackupGlyph.CloudSync, small = true)
                }),
            )
        }
        Column(Modifier.fillMaxSize()) {
            if (sticky) header()
            Column(Modifier.fillMaxWidth().weight(1f)
                .background(if (compact) colors.surface else colors.surfaceContainerLowest)
                .verticalScroll(scroll)) {
                if (!sticky) header()
                val inset = if (compact) 16.dp else 24.dp
                val width = if (compact) Modifier else Modifier.widthIn(max = DesktopSettingsMaxWidth)
                Column(width.fillMaxWidth().padding(start = inset, end = inset, top = inset, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(24.dp)) {
                    if (error && message != null) {
                        Text(stringResource(message), Modifier.testTag("backupNotice")
                            .semantics { liveRegion = LiveRegionMode.Polite }, color = colors.error)
                    }
                    if (storage) {
                        DesktopStorage(actions, choose, idle, schedule?.getOrNull())
                    } else if (compact) {
                        MobileBackup(actions, choose, idle, artwork, encrypted, automatic)
                    } else {
                        automatic()
                        DesktopBackup(actions, choose, idle, artwork, encrypted)
                        actions.openStorage?.let { open ->
                            BackupPill(Res.string.storage_title, "backupStorage", idle, open,
                                Modifier.align(Alignment.End).focusRequester(restoreStorageFocus), small = true)
                        }
                    }
                    if (!storage && compact && actions.archive != null && actions.restoreArchive != null) {
                        HorizontalDivider()
                        DesktopIntro(Res.string.complete_title, Res.string.complete_hint)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            BackupPill(Res.string.complete_save, "archiveSave", idle, actions.archive)
                            BackupPill(Res.string.complete_open, "archiveOpen", idle, actions.restoreArchive)
                        }
                    }
                    if (!storage && compact) LocalSettingsHome.current?.backup?.let { WorkingDirectorySettings(it, idle) }
                }
            }
        }
        if (!error && message != null) {
            val position = if (compact) Alignment.BottomCenter else Alignment.BottomEnd
            val width = if (compact) Modifier.widthIn(max = 384.dp).fillMaxWidth() else Modifier.widthIn(max = 520.dp)
            Surface(Modifier.align(position).padding(if (compact) 16.dp else 24.dp).then(width),
                shape = PanelShape, color = colors.primary, contentColor = colors.onPrimary, shadowElevation = 4.dp) {
                Row(Modifier.padding(horizontal = if (compact) 16.dp else 12.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (busy) StitchSpinner(Modifier.size(18.dp), color = colors.onPrimary, strokeWidth = 2.dp)
                    else if (completed) BackupIcon(BackupGlyph.Complete, Modifier.size(18.dp))
                    Text(stringResource(message), Modifier.testTag("backupNotice")
                        .semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun DesktopBackup(
    actions: BackupActions, choose: FocusRequester, idle: Boolean, artwork: Boolean, encrypted: Boolean,
) {
    val exportInfo = stringResource(Res.string.backup_export_info)
    val restoreInfo = stringResource(Res.string.backup_restore_info)
    SettingsSection(Res.string.backup_export_title) {
        ArtworkOption(artwork, idle, actions.artwork, compact = false)
        HorizontalDivider()
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
            ProtectionLine(actions.protect, encrypted, idle, compact = false)
        }
        HorizontalDivider()
        DesktopBackupRow(Res.string.backup_json_label) {
            SettingsButton(stringResource(Res.string.backup_select_entries), "backupChoose", actions.choose,
                Modifier.focusRequester(choose), enabled = idle, small = true, minHeight = 36.dp)
            SettingsButton(stringResource(Res.string.backup_export), "backupExport", actions.export,
                Modifier.semantics { stateDescription = exportInfo }, enabled = idle, filled = true, minHeight = 36.dp)
        }
    }
    SettingsSection(Res.string.backup_restore_title) {
        DesktopBackupRow(Res.string.backup_restore_label) {
            SettingsButton(stringResource(Res.string.backup_open), "backupOpen", actions.open,
                Modifier.semantics { stateDescription = restoreInfo }, enabled = idle, small = true, minHeight = 36.dp)
        }
    }
    SettingsSection(Res.string.csv_title) {
        val privacy = stringResource(Res.string.backup_sheet_privacy)
        val detail = Modifier.semantics { stateDescription = privacy }
        DesktopBackupRow(Res.string.backup_xlsx) {
            SettingsButton(stringResource(Res.string.backup_xlsx_short), "backupXlsx", actions.workbook,
                detail, enabled = idle, small = true, minHeight = 36.dp,
                leading = { BackupIcon(BackupGlyph.Table, Modifier.size(16.dp)) })
        }
        HorizontalDivider()
        DesktopBackupRow(Res.string.backup_csv_label) {
            SettingsButton(stringResource(Res.string.csv_export), "backupCsv", actions.csv,
                detail, enabled = idle, small = true, minHeight = 36.dp,
                leading = { StitchIcon(Glyph.Download, Modifier.size(16.dp)) })
        }
    }
}

@Composable
private fun DesktopBackupRow(label: StringResource, actions: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
        val caption = stringResource(label)
        val buttons = @Composable {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(8.dp)) { actions() }
        }
        if (maxWidth < 540.dp * layoutFontScale) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(caption, style = MaterialTheme.typography.labelLarge)
                buttons()
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(caption, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                buttons()
            }
        }
    }
}

@Composable
private fun ArtworkOption(artwork: Boolean, idle: Boolean, change: (Boolean) -> Unit, compact: Boolean) {
    val warning = stringResource(Res.string.backup_mobile_art_info)
    Row(Modifier.fillMaxWidth().testTag("backupArtwork")
        .toggleable(artwork, enabled = idle, role = Role.Switch, onValueChange = change)
        .padding(horizontal = if (compact) 14.dp else 16.dp, vertical = if (compact) 12.dp else 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(Res.string.backup_mobile_art), style = MaterialTheme.typography.labelLarge)
            if (artwork) Text(warning, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        StitchSwitch(artwork, null, enabled = idle)
    }
}

@Composable
private fun DesktopStorage(
    actions: BackupActions, choose: FocusRequester, idle: Boolean, schedule: VaultSchedule?,
) {
    val colors = MaterialTheme.colorScheme
    LocalSettingsHome.current?.backup?.let { WorkingDirectorySettings(it, idle) }
    val archive = actions.archive
    val restore = actions.restoreArchive
    if (archive != null && restore != null) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(Res.string.storage_export), Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium)
            FlowRow(Modifier.fillMaxWidth().background(colors.surfaceContainerLow, PanelShape).padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(Res.string.storage_export_info), Modifier.weight(1f).widthIn(min = 160.dp),
                    style = MaterialTheme.typography.bodySmall)
                BackupPill(Res.string.storage_subset, "archiveChoose", idle, actions.choose, Modifier.focusRequester(choose), small = true)
                BackupPill(Res.string.storage_complete, "archiveSave", idle, archive, primary = true, small = true)
            }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(Res.string.complete_hint), Modifier.weight(1f).widthIn(min = 190.dp),
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                BackupPill(Res.string.complete_open, "archiveOpen", idle, restore, small = true)
            }
            HorizontalDivider(Modifier.padding(top = 12.dp))
        }
    }
    actions.vault?.let { open ->
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(Res.string.storage_versions), Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium)
            SettingsPanel(Modifier.fillMaxWidth()) {
                FlowRow(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).widthIn(min = 160.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        schedule?.lastMillis?.let { last ->
                            Text(stringResource(Res.string.vault_last, vaultDate(last)), style = MaterialTheme.typography.titleSmall)
                        }
                        if (schedule?.failed == true) Text(stringResource(Res.string.vault_last_failed),
                            color = colors.error, style = MaterialTheme.typography.bodySmall)
                        Text(stringResource(Res.string.storage_versions_info), style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant)
                    }
                    BackupPill(Res.string.storage_versions_open, "backupVersions", idle, open,
                        icon = BackupGlyph.CloudSync, small = true)
                }
            }
        }
    }
}

@Composable
internal fun BackupSheetActions(enabled: Boolean, workbook: () -> Unit, csv: () -> Unit) {
    val privacy = stringResource(Res.string.backup_sheet_privacy)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BackupPill(Res.string.backup_xlsx, "backupXlsx", enabled, workbook,
            Modifier.semantics { stateDescription = privacy }, icon = BackupGlyph.Table)
        BackupPill(Res.string.csv_export, "backupCsv", enabled, csv, Modifier.semantics { stateDescription = privacy })
    }
}

@Composable
private fun DesktopIntro(title: StringResource, info: StringResource) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(title), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        Text(stringResource(info), color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun BackupPill(
    label: StringResource, tag: String, enabled: Boolean, action: () -> Unit, modifier: Modifier = Modifier,
    primary: Boolean = false, small: Boolean = false, icon: BackupGlyph? = null,
) {
    SettingsButton(stringResource(label), tag, action, modifier, enabled = enabled, filled = primary, small = small,
        leading = if (icon == null) null else ({ BackupIcon(icon, Modifier.size(16.dp), LocalContentColor.current) }))
}

@Composable
private fun MobileBackup(
    actions: BackupActions, choose: FocusRequester, idle: Boolean, artwork: Boolean, encrypted: Boolean,
    automatic: @Composable () -> Unit,
) {
    actions.vault?.let { open ->
        BackupCard {
            BackupRow(Res.string.vault_open, "backupVault", open, idle, cloud = true)
        }
    }
    automatic()
    val exportInfo = stringResource(Res.string.backup_export_info)
    val restoreInfo = stringResource(Res.string.backup_restore_info)
    BackupSection(Res.string.backup_export_title) {
        ArtworkOption(artwork, idle, actions.artwork, compact = true)
        HorizontalDivider()
        Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 1.dp)) {
            ProtectionLine(actions.protect, encrypted, idle, compact = true)
        }
        HorizontalDivider()
        BackupRow(Res.string.backup_mobile_json, "backupExport", actions.export, idle,
            Modifier.semantics { stateDescription = exportInfo }, export = true)
        HorizontalDivider()
        BackupRow(Res.string.backup_mobile_choose, "backupChoose", actions.choose, idle, Modifier.focusRequester(choose))
    }
    BackupSection(Res.string.backup_restore_title) {
        BackupRow(Res.string.backup_open, "backupOpen", actions.open, idle,
            Modifier.semantics { stateDescription = restoreInfo })
    }
    BackupSection(Res.string.csv_title) {
        val privacy = stringResource(Res.string.backup_sheet_privacy)
        val detail = Modifier.semantics { stateDescription = privacy }
        BackupRow(Res.string.backup_mobile_xlsx, "backupXlsx", actions.workbook, idle, detail, download = true)
        HorizontalDivider()
        BackupRow(Res.string.backup_mobile_csv, "backupCsv", actions.csv, idle, detail, download = true)
    }
}

@Composable
private fun BackupCard(content: @Composable ColumnScope.() -> Unit) {
    SettingsPanel(Modifier.fillMaxWidth()) { Column(content = content) }
}

@Composable
private fun BackupSection(title: StringResource, content: @Composable ColumnScope.() -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(title), Modifier.padding(horizontal = 4.dp).semantics { heading() }, color = muted,
            style = MaterialTheme.typography.labelMedium)
        BackupCard(content)
    }
}

@Composable
private fun BackupRow(
    title: StringResource, tag: String, onClick: () -> Unit, enabled: Boolean, modifier: Modifier = Modifier,
    cloud: Boolean = false, export: Boolean = false, download: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth().testTag(tag).settingsRowAction(enabled, onClick)
        .padding(horizontal = 14.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (cloud) BackupIcon(BackupGlyph.CloudSync, Modifier.size(18.dp), colors.onSurfaceVariant)
        Text(stringResource(title), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (export) Text(stringResource(Res.string.backup_mobile_action), color = colors.onSurface,
                style = MaterialTheme.typography.labelMedium)
            StitchIcon(if (download) Glyph.Download else Glyph.ChevronRight, Modifier.size(18.dp), colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun ProtectionLine(change: ((Boolean) -> Unit)?, encrypted: Boolean, enabled: Boolean, compact: Boolean) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    if (change == null) {
        Text(stringResource(Res.string.backup_privacy), style = type.bodySmall, color = colors.onSurfaceVariant)
        return
    }
    val label = stringResource(Res.string.backup_method)
    val caption = @Composable { modifier: Modifier ->
        Text(label, modifier, style = type.labelLarge, color = colors.onSurface)
    }
    val group = stringResource(Res.string.backup_mode)
    val choices = @Composable {
        FlowRow(Modifier.selectableGroup().semantics { contentDescription = group }
            .settingsSegmentTrack(colors.surfaceContainerLow, compact)) {
            for (protect in listOf(true, false)) {
                SettingsSegment(if (protect) "backupModePassword" else "backupModePlain",
                    stringResource(if (protect) Res.string.backup_encrypted else Res.string.backup_once),
                    encrypted == protect, enabled, small = true) { change(protect) }
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val threshold = if (compact) 275.dp else 440.dp
        if (maxWidth < threshold * layoutFontScale) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                caption(Modifier)
                choices()
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                caption(Modifier.weight(1f))
                choices()
            }
        }
    }
}
