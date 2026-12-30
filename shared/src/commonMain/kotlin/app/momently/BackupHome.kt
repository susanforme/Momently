package app.momently

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.luminance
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
    completed: Boolean, busy: Boolean,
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
                if (!compact) HorizontalDivider()
            }
        }
        val header = @Composable {
            SettingsDetailHeader(
                stringResource(Res.string.backup_title), stringResource(Res.string.backup_back),
                actions.back, Modifier.focusRequester(back).testTag("backupBack"), idle,
                action = if (compact || vault == null) null else ({
                    BackupPill(Res.string.vault_open, "backupVault", idle, vault,
                        icon = BackupGlyph.CloudSync, small = true)
                }),
            )
        }
        Column(Modifier.fillMaxSize()) {
            if (sticky) header()
            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(scroll)) {
                if (!sticky) header()
                val inset = if (compact) 16.dp else 24.dp
                val width = if (compact) Modifier else Modifier.widthIn(max = DesktopSettingsMaxWidth)
                Column(width.fillMaxWidth().padding(start = inset, end = inset, top = inset, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(24.dp)) {
                    if (error && message != null) {
                        Text(stringResource(message), Modifier.testTag("backupNotice")
                            .semantics { liveRegion = LiveRegionMode.Polite }, color = colors.error)
                    }
                    if (compact) {
                        MobileBackup(actions, choose, idle, artwork, encrypted, automatic)
                    } else {
                        automatic()
                        DesktopBackup(actions, choose, idle, artwork, encrypted, schedule?.getOrNull())
                    }
                    if (compact && actions.archive != null && actions.restoreArchive != null) {
                        HorizontalDivider()
                        DesktopIntro(Res.string.complete_title, Res.string.complete_hint)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            BackupPill(Res.string.complete_save, "archiveSave", idle, actions.archive)
                            BackupPill(Res.string.complete_open, "archiveOpen", idle, actions.restoreArchive)
                        }
                    }
                    if (compact) LocalSettingsHome.current?.backup?.let { WorkingDirectorySettings(it, idle) }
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
                    if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = colors.onPrimary, strokeWidth = 2.dp)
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
    schedule: VaultSchedule?,
) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        DesktopIntro(Res.string.backup_export_title, Res.string.backup_export_info)
        Row(Modifier.fillMaxWidth().testTag("backupArtwork")
            .toggleable(artwork, enabled = idle, role = Role.Checkbox, onValueChange = actions.artwork),
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val fill = if (artwork) colors.primary else colors.surfaceContainerLowest
            val outline = if (artwork) colors.primary else colors.outline
            Box(Modifier.padding(top = 2.dp).size(16.dp).background(fill, MaterialTheme.shapes.extraSmall)
                .border(1.dp, outline, MaterialTheme.shapes.extraSmall)) {
                if (artwork) StitchIcon(Glyph.Check, Modifier.size(16.dp), colors.onPrimary)
            }
            Text(stringResource(Res.string.backup_artwork), style = MaterialTheme.typography.bodyMedium)
        }
        Box(Modifier.fillMaxWidth().background(colors.surfaceContainerLow, PanelShape)
            .padding(horizontal = 16.dp, vertical = 12.dp)) {
            ProtectionLine(actions.protect, encrypted, idle, compact = false)
        }
        FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BackupPill(Res.string.backup_export, "backupExport", idle, actions.export, primary = true)
            BackupPill(Res.string.selection_open, "backupChoose", idle, actions.choose, Modifier.focusRequester(choose))
        }
    }
    HorizontalDivider()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        DesktopIntro(Res.string.backup_restore_title, Res.string.backup_restore_info)
        BackupPill(Res.string.backup_open, "backupOpen", idle, actions.open)
    }
    HorizontalDivider()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        DesktopIntro(Res.string.csv_title, Res.string.backup_sheets)
        BackupSheetActions(idle, actions.workbook, actions.csv)
    }
    LocalSettingsHome.current?.backup?.let { backup ->
        HorizontalDivider()
        WorkingDirectorySettings(backup, idle)
    }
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
                BackupPill(Res.string.storage_subset, "archiveChoose", idle, actions.choose, small = true)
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
    val colors = MaterialTheme.colorScheme
    val border = if (primary) Modifier else Modifier.border(1.dp, colors.outlineVariant, PanelShape)
    val ink = if (primary) colors.onPrimary else colors.onSurface
    Row(modifier.testTag(tag).clip(PanelShape).then(border)
        .background(if (primary) colors.primary else colors.surfaceContainerLowest)
        .clickable(enabled = enabled, role = Role.Button, onClick = action)
        .heightIn(min = if (small) 32.dp else 40.dp)
        .padding(horizontal = if (small) 12.dp else 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) BackupIcon(icon, Modifier.size(16.dp), ink)
        Text(stringResource(label), color = ink, style = if (primary) MaterialTheme.typography.labelLarge
            else MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun MobileBackup(
    actions: BackupActions, choose: FocusRequester, idle: Boolean, artwork: Boolean, encrypted: Boolean,
    automatic: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    actions.vault?.let { open ->
        BackupCard {
            BackupRow(Res.string.vault_open, "backupVault", open, idle, cloud = true)
        }
    }
    automatic()
    BackupSection(Res.string.backup_export_title, Res.string.backup_mobile_details) {
        Row(Modifier.fillMaxWidth().testTag("backupArtwork")
            .toggleable(artwork, enabled = idle, role = Role.Switch, onValueChange = actions.artwork)
            .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(Res.string.backup_mobile_art), style = type.labelLarge)
                Text(stringResource(Res.string.backup_mobile_art_info), style = type.bodySmall,
                    color = colors.onSurfaceVariant)
            }
            Box(Modifier.size(44.dp, 24.dp).background(if (artwork) colors.primary else colors.surfaceVariant,
                CircleShape).padding(4.dp), contentAlignment = if (artwork) Alignment.CenterEnd else Alignment.CenterStart) {
                val thumb = if (!artwork && colors.surfaceContainerLowest.luminance() < .5f) {
                    colors.onSurfaceVariant
                } else colors.surfaceContainerLowest
                Spacer(Modifier.size(16.dp).shadow(1.dp, CircleShape).background(thumb))
            }
        }
        HorizontalDivider()
        Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
            ProtectionLine(actions.protect, encrypted, idle, compact = true)
        }
        HorizontalDivider()
        BackupRow(Res.string.backup_mobile_json, "backupExport", actions.export, idle, export = true)
        HorizontalDivider()
        BackupRow(Res.string.backup_mobile_choose, "backupChoose", actions.choose, idle, Modifier.focusRequester(choose))
    }
    BackupSection(Res.string.backup_restore_title, Res.string.backup_mobile_restore) {
        BackupRow(Res.string.backup_open, "backupOpen", actions.open, idle)
    }
    BackupSection(Res.string.csv_title, Res.string.backup_mobile_sheets) {
        val privacy = stringResource(Res.string.backup_sheet_privacy)
        val detail = Modifier.semantics { stateDescription = privacy }
        BackupRow(Res.string.backup_mobile_xlsx, "backupXlsx", actions.workbook, idle, detail, download = true)
        HorizontalDivider()
        BackupRow(Res.string.backup_mobile_csv, "backupCsv", actions.csv, idle, detail, download = true)
    }
}

@Composable
private fun BackupCard(content: @Composable ColumnScope.() -> Unit) {
    val shape = PanelShape
    Column(Modifier.fillMaxWidth().clip(shape).border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
        .padding(1.dp), content = content)
}

@Composable
private fun BackupSection(title: StringResource, info: StringResource, content: @Composable ColumnScope.() -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(title), Modifier.padding(horizontal = 4.dp).semantics { heading() }, color = muted,
            style = MaterialTheme.typography.labelMedium)
        BackupCard(content)
        Text(stringResource(info), Modifier.padding(horizontal = 4.dp), color = muted,
            style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun BackupRow(
    title: StringResource, tag: String, onClick: () -> Unit, enabled: Boolean, modifier: Modifier = Modifier,
    cloud: Boolean = false, export: Boolean = false, download: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth().testTag(tag).clickable(enabled, role = Role.Button, onClick = onClick)
        .heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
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
    val label = stringResource(if (compact) Res.string.backup_method else Res.string.protection_default)
    val caption = @Composable { modifier: Modifier ->
        Text(label, modifier, style = if (compact) type.labelLarge else type.bodySmall,
            color = if (compact) colors.onSurface else colors.onSurfaceVariant)
    }
    val group = stringResource(Res.string.backup_mode)
    val choices = @Composable {
        FlowRow(Modifier.selectableGroup().semantics { contentDescription = group }
            .background(if (compact) colors.surfaceContainerLow else colors.surfaceContainer, PanelShape)
            .padding(2.dp)) {
            for (protect in listOf(true, false)) {
                val active = encrypted == protect
                val shape = MaterialTheme.shapes.small
                val highlight = if (active) Modifier.shadow(1.dp, shape).background(colors.surfaceContainerLowest)
                    else Modifier
                Box(Modifier.testTag(if (protect) "backupModePassword" else "backupModePlain")
                    .then(highlight).clip(shape)
                    .selectable(active, enabled, role = Role.RadioButton) { change(protect) }
                    .heightIn(min = 22.dp)
                    .padding(horizontal = 10.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
                    Text(stringResource(if (protect) Res.string.backup_encrypted else Res.string.backup_once),
                        style = type.labelSmall, color = if (active) colors.onSurface else colors.onSurfaceVariant)
                }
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
