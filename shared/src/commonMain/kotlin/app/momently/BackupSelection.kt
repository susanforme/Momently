package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.momently.media.LibraryBackup
import app.momently.media.ManagedEntry
import app.momently.media.MediaKind
import app.momently.media.MediaRef
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import org.jetbrains.compose.resources.stringResource

private enum class ExportGroup { Library, Trash, Selected }

@Composable
internal fun BackupSelection(
    backup: LibraryBackup,
    enabled: Boolean,
    includeArtwork: Boolean,
    selected: Set<MediaRef>,
    select: (Set<MediaRef>) -> Unit,
    cancelFocus: FocusRequester,
    cancel: () -> Unit,
    export: () -> Unit,
) {
    var attempt by remember { mutableIntStateOf(0) }
    val loaded by produceState<Result<List<ManagedEntry>>?>(null, backup, attempt) {
        value = null
        value = try {
            Result.success(backup.exportEntries())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Result.failure(failure)
        }
    }
    StitchTextButton(cancel, Modifier.focusRequester(cancelFocus).testTag("backupSelectionCancel"), enabled = enabled) {
        StitchIcon(Glyph.Close, Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(stringResource(Res.string.selection_cancel))
    }
    val status = loaded
    if (status == null) {
        BusyBar(Modifier.fillMaxWidth())
        return
    }
    val entries = status.getOrNull()
    if (entries == null) {
        Text(stringResource(Res.string.shelf_load_error), color = MaterialTheme.colorScheme.error)
        StitchTextButton({ attempt++ }, Modifier.testTag("backupSelectionRetry"), enabled = enabled) {
            Text(stringResource(Res.string.load_again))
        }
        return
    }
    var group by remember { mutableStateOf(ExportGroup.Library) }
    var kind by remember { mutableStateOf<MediaKind?>(null) }
    val queryState = rememberTextFieldState()
    val query = queryState.text.toString()
    val chosen = remember(entries, selected) { entries.filter { it.ref in selected } }
    val rows = remember(entries, group, kind, query, if (group == ExportGroup.Selected) selected else null) {
        val term = query.trim()
        entries.filter { item ->
            val belongs = when (group) {
                ExportGroup.Library -> !item.trashed
                ExportGroup.Trash -> item.trashed
                ExportGroup.Selected -> item.ref in selected
            }
            belongs && (kind == null || item.ref.kind == kind) &&
                (term.isBlank() || item.title.contains(term, true) || item.detail.contains(term, true) ||
                    item.tags.any { it.contains(term, true) })
        }
    }
    val duplicateNames = remember(entries) { entries.groupingBy { it.ref.kind to it.title }.eachCount() }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (tab in ExportGroup.entries) {
            val label = when (tab) {
                ExportGroup.Library -> Res.string.manage_library
                ExportGroup.Trash -> Res.string.manage_trash
                ExportGroup.Selected -> Res.string.selection_review
            }
            StitchChoice(group == tab, {
                group = tab
                kind = null
                queryState.clearText()
            }, label = { Text(stringResource(label)) }, enabled = enabled,
                modifier = Modifier.testTag("backupGroup-$tab"))
        }
    }
    StitchSearch(queryState, stringResource(Res.string.manage_query),
        Modifier.fillMaxWidth().testTag("backupSelectionQuery"), enabled = enabled)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (category in listOf(null) + MediaKind.entries) {
            StitchChoice(kind == category, { kind = category }, enabled = enabled,
                modifier = Modifier.testTag("backupKind-" + (category?.name ?: "all")),
                label = { Text(category?.label() ?: stringResource(Res.string.manage_all_kinds)) })
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        StitchTextButton({ select(selected + rows.map { it.ref }) }, Modifier.testTag("backupSelectVisible"),
            enabled = enabled && rows.any { it.ref !in selected }) {
            Text(stringResource(Res.string.selection_list, rows.size))
        }
        StitchTextButton({ select(emptySet()) }, Modifier.testTag("backupSelectionClear"),
            enabled = enabled && selected.isNotEmpty()) {
            Text(stringResource(Res.string.selection_clear))
        }
    }
    if (rows.isEmpty()) {
        Text(stringResource(Res.string.manage_empty), Modifier.testTag("backupSelectionEmpty"))
    } else key(group, kind, query) {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 272.dp).testTag("backupChoices")) {
            items(rows, key = { it.ref.kind.name + ":" + it.ref.id }) { item ->
                val ref = item.ref
                val checked = ref in selected
                Row(
                    Modifier.fillMaxWidth().testTag("backupPick-" + ref.kind.name + "-" + ref.id)
                        .settingsRowCheck(checked, enabled) {
                            select(if (it) selected + ref else selected - ref)
                        }.padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StitchCheckbox(checked, null, enabled = enabled)
                    Column(Modifier.weight(1f)) {
                        Text(item.title, style = MaterialTheme.typography.titleMedium)
                        val label = listOfNotNull(
                            ref.kind.label(), item.detail.takeIf { it.isNotBlank() },
                            if (item.trashed) stringResource(Res.string.manage_trash) else null,
                            if (duplicateNames[ref.kind to item.title] != 1) ref.id.takeLast(8) else null,
                        ).joinToString(" · ")
                        Text(label, style = MaterialTheme.typography.bodySmall, color = if (checked) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                HorizontalDivider()
            }
        }
    }
    Text(stringResource(Res.string.selection_count, chosen.size, chosen.count { it.trashed }),
        Modifier.testTag("backupSelectionCount").semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.titleSmall)
    Text(stringResource(if (includeArtwork) Res.string.selection_with_art else Res.string.selection_without_art),
        Modifier.testTag("backupSelectionArtwork"), style = MaterialTheme.typography.bodySmall)
    Text(stringResource(Res.string.selection_scope), style = MaterialTheme.typography.bodySmall)
    if (chosen.size != selected.size) Text(stringResource(Res.string.selection_stale),
        color = MaterialTheme.colorScheme.error)
    SettingsButton(stringResource(Res.string.selection_export, chosen.size), "backupExportSelection", export,
        enabled = enabled && chosen.isNotEmpty() && chosen.size == selected.size, filled = true)
}
