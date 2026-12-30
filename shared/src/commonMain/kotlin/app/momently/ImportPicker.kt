package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.momently.media.*
import app.momently.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun ImportPicker(review: ImportReview, idle: Boolean, choose: (Set<MediaRef>) -> Unit) {
    val queryState = remember(review) { TextFieldState() }
    val query = queryState.text.toString()
    var conflictsOnly by remember(review) { mutableStateOf(false) }
    var chosen by remember(review) { mutableStateOf(emptySet<MediaRef>()) }
    val rows = remember(review, query, conflictsOnly) {
        val needle = query.trim()
        review.entries.filter { entry ->
            (!conflictsOnly || entry.conflict != null) &&
                (needle.isEmpty() || entry.title.contains(needle, true) || entry.detail.contains(needle, true))
        }
    }
    val selectable = remember(rows) { rows.filter { it.conflict == null }.map { it.ref } }
    Text(stringResource(Res.string.import_scope), style = MaterialTheme.typography.bodySmall)
    StitchSearch(queryState, stringResource(Res.string.import_query),
        Modifier.fillMaxWidth().testTag("importQuery"), enabled = idle)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
        if ((review.skipped ?: 0) > 0) {
            StitchChoice(conflictsOnly, { conflictsOnly = !conflictsOnly }, enabled = idle,
                label = { Text(stringResource(Res.string.import_conflicts)) },
                modifier = Modifier.testTag("importConflicts"))
        }
        StitchTextButton({ chosen = chosen + selectable }, enabled = idle && selectable.any { it !in chosen },
            modifier = Modifier.testTag("importAddVisible")) {
            Text(stringResource(Res.string.import_visible, selectable.size))
        }
        StitchTextButton({ chosen = emptySet() }, enabled = idle && chosen.isNotEmpty()) {
            Text(stringResource(Res.string.selection_clear))
        }
    }
    if (rows.isEmpty()) Text(stringResource(Res.string.manage_empty))
    else key(query, conflictsOnly) {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp).testTag("importRows")) {
            items(rows, key = { it.ref.kind.name + ":" + it.ref.id }) { row ->
                val checked = row.ref in chosen
                Row(Modifier.fillMaxWidth().testTag("importPick-" + row.ref.id)
                    .toggleable(checked, enabled = idle && row.conflict == null, role = Role.Checkbox) {
                        chosen = if (it) chosen + row.ref else chosen - row.ref
                    }.heightIn(min = 48.dp).padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Gap)) {
                    StitchCheckbox(checked, onCheckedChange = null, enabled = idle && row.conflict == null)
                    Column(Modifier.weight(1f)) {
                        Text(row.title)
                        val trash = if (row.trashed) stringResource(Res.string.manage_trash) else ""
                        Text(listOf(row.ref.kind.label(), row.detail, trash, row.ref.id.takeLast(8))
                            .filter(String::isNotBlank).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                        row.conflict?.let {
                            Text(stringResource(when (it) {
                                ImportConflict.ENTRY -> Res.string.import_entry
                                ImportConflict.CHILD -> Res.string.import_child
                                ImportConflict.MUSIC_IDENTITY -> Res.string.import_music
                            }), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
                HorizontalDivider()
            }
        }
    }
    StitchButton({ choose(chosen) }, Modifier.testTag("importReviewSelection")
        .semantics { liveRegion = LiveRegionMode.Polite }, enabled = idle && chosen.isNotEmpty()) {
        Text(stringResource(Res.string.import_review, chosen.size))
    }
}
