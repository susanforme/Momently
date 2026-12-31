package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.momently.media.FileMergeReview
import app.momently.media.MediaRef
import app.momently.media.WorkKey
import app.momently.media.WorkMatch
import app.momently.media.WorkPair
import app.momently.resources.*
import org.jetbrains.compose.resources.stringResource

private fun WorkKey.description() = listOfNotNull(
    title, year?.toString(), creator, country, platform, edition, album,
    disc?.let { "◉ $it" }, track?.let { "#$it" },
    external.entries.joinToString(" · ") { (provider, value) -> "${provider.name} $value" },
).filter { it.isNotBlank() }.joinToString(" · ")

@Composable
internal fun WorkPairPicker(
    pairs: List<WorkPair>, idle: Boolean, submit: (Map<MediaRef, MediaRef>) -> Unit, cancel: () -> Unit,
) {
    val choices = remember(pairs) { mutableStateMapOf<MediaRef, MediaRef>() }
    Text(stringResource(Res.string.work_pairs_title, choices.size, pairs.size), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(Res.string.work_pairs_hint))
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 440.dp).testTag("workPairs"),
        verticalArrangement = Arrangement.spacedBy(Gap)) {
        itemsIndexed(pairs) { index, pair ->
            val local = MediaRef(pair.first.kind, pair.first.id)
            val incoming = MediaRef(pair.second.kind, pair.second.id)
            val selected = choices[incoming] == local
            val enabled = idle && (selected || (incoming !in choices && local !in choices.values))
            SettingsPanel(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth().testTag("workPair-$index")
                        .toggleable(selected, enabled = enabled, role = Role.Checkbox) { checked ->
                            if (checked) choices[incoming] = local else choices.remove(incoming)
                        }.padding(Gap),
                    horizontalArrangement = Arrangement.spacedBy(Gap), verticalAlignment = Alignment.CenterVertically,
                ) {
                    StitchCheckbox(selected, onCheckedChange = null, enabled = enabled)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val level = if (pair.match == WorkMatch.LIKELY) Res.string.work_pairs_likely
                            else Res.string.work_pairs_possible
                        Text(pair.first.kind.label() + " · " + stringResource(level),
                            style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                        Text(stringResource(Res.string.vault_here) + " · " + pair.first.description())
                        Text(stringResource(Res.string.work_pairs_incoming) + " · " + pair.second.description())
                    }
                }
            }
        }
    }
    StitchButton({ submit(choices.toMap()) }, Modifier.testTag("workPairsReview"), enabled = idle) {
        Text(stringResource(Res.string.file_merge_review))
    }
    StitchTextButton(cancel, enabled = idle) { Text(stringResource(Res.string.cancel_label)) }
}

@Composable
internal fun FileMergeChanges(
    review: FileMergeReview, idle: Boolean, confirm: (Map<String, Boolean>) -> Unit, cancel: () -> Unit,
) {
    val choices = remember(review) { mutableStateMapOf<String, Boolean>() }
    if (review.changes.isEmpty() && review.conflicts.isEmpty()) {
        Text(stringResource(Res.string.file_merge_unchanged))
    } else {
        if (review.changes.isNotEmpty()) ChangeList(review.changes, incoming = true, file = true)
        ConflictChoices(review.conflicts, choices, idle, file = true)
        Text(stringResource(Res.string.file_merge_warning))
        StitchButton({ confirm(choices.toMap()) }, Modifier.testTag("backupMergeConfirm"),
            enabled = idle && choices.size == review.conflicts.size) {
            Text(stringResource(Res.string.file_merge_confirm))
        }
    }
    StitchTextButton(cancel, enabled = idle) { Text(stringResource(Res.string.cancel_label)) }
}
