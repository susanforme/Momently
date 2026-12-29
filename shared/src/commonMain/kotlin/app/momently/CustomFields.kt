package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun CustomFields(ref: MediaRef, store: EnrichmentStore) = key(ref, store) {
    var expanded by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var failed by remember(attempt) { mutableStateOf(false) }
    val fields by remember(attempt) {
        store.customFields(ref).catch { failed = true }
    }.collectAsState(initial = null)
    val rows = fields
    when {
        failed -> TextButton({ attempt++ }) { Text(stringResource(Res.string.custom_retry)) }
        rows == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
        else -> Column(Modifier.fillMaxWidth()) {
            MovieDetailRow(stringResource(Res.string.custom_title), rows.size.toString(),
                "customFields", expanded) { expanded = !expanded }
            if (expanded) FieldList(ref, store, rows)
        }
    }
}

@Composable
private fun FieldList(ref: MediaRef, store: EnrichmentStore, rows: List<CustomField>) {
    var editor by remember { mutableStateOf(false) }
    var previous by remember { mutableStateOf<CustomField?>(null) }
    var pending by remember { mutableStateOf<CustomField?>(null) }
    var removed by remember { mutableStateOf<CustomField?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun change(field: CustomField, undo: Boolean) {
        if (busy) return
        busy = true
        failed = false
        scope.launch {
            try {
                if (undo) store.saveCustomField(ref, field) else store.deleteCustomField(ref, field)
                removed = if (undo) null else field
                pending = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            } finally {
                busy = false
            }
        }
    }
    val colors = MaterialTheme.colorScheme
    Text(stringResource(Res.string.custom_local), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    removed?.let { field ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(Res.string.custom_deleted, field.name),
                Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite })
            TextButton({ change(field, true) }, Modifier.testTag("customUndo"), enabled = !busy) {
                Text(stringResource(Res.string.manage_undo))
            }
        }
    }
    if (failed && pending == null) Text(stringResource(Res.string.custom_action_error), color = colors.error)
    TextButton({ previous = null; editor = true }, Modifier.testTag("customAdd"), enabled = !busy) {
        StitchIcon(Glyph.Plus)
        Text(stringResource(Res.string.custom_add))
    }
    rows.forEachIndexed { index, field ->
        key(field.name) {
            HorizontalDivider()
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(field.name, style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                    Text(field.value, style = MaterialTheme.typography.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
                }
                val edit = stringResource(Res.string.custom_edit) + " · " + field.name
                val delete = stringResource(Res.string.custom_delete) + " · " + field.name
                IconButton({ previous = field; editor = true }, Modifier.testTag("customEdit-$index")
                    .semantics { contentDescription = edit }, enabled = !busy) { StitchIcon(Glyph.Edit) }
                IconButton({ failed = false; pending = field }, Modifier.testTag("customDelete-$index")
                    .semantics { contentDescription = delete }, enabled = !busy) { StitchIcon(Glyph.Trash, tint = colors.error) }
            }
        }
    }
    if (editor) FieldEditor(previous, rows, { editor = false }) {
        store.saveCustomField(ref, it, previous)
        if (removed?.name == it.name) removed = null
        failed = false
    }
    pending?.let { field ->
        fun cancel() { if (!busy) { pending = null; failed = false } }
        AlertDialog(
            onDismissRequest = ::cancel,
            title = { Text(stringResource(Res.string.custom_delete)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(stringResource(Res.string.custom_delete_prompt, field.name))
                    Text(field.value, style = MaterialTheme.typography.bodyMedium)
                    if (failed) Text(stringResource(Res.string.custom_action_error), color = colors.error)
                }
            },
            confirmButton = {
                TextButton({ change(field, false) }, Modifier.testTag("customDeleteConfirm"), enabled = !busy) {
                    Text(stringResource(Res.string.custom_delete), color = colors.error)
                }
            },
            dismissButton = {
                TextButton(::cancel, Modifier.testTag("customDeleteCancel"), enabled = !busy) {
                    Text(stringResource(Res.string.cancel_label))
                }
            },
        )
    }
}

@Composable
private fun FieldEditor(
    previous: CustomField?, rows: List<CustomField>, close: () -> Unit, save: suspend (CustomField) -> Unit,
) {
    var label by remember { mutableStateOf(previous?.name.orEmpty()) }
    var text by remember { mutableStateOf(previous?.value.orEmpty()) }
    val name = label.trim()
    val value = text.trim()
    val duplicate = rows.any { it.name == name && it != previous }
    val stale = previous != null && previous !in rows
    val validName = CustomField.validName(name)
    val validValue = CustomField.validValue(value)
    val focus = remember { FocusRequester() }
    EntryDialog(
        stringResource(if (previous == null) Res.string.custom_add else Res.string.custom_edit),
        dirty = label != previous?.name.orEmpty() || text != previous?.value.orEmpty(),
        valid = validName && validValue && !duplicate && !stale &&
            (previous == null || previous.name != name || previous.value != value),
        onDismiss = close, onSave = { save(CustomField(name, value)) },
    ) {
        val error = MaterialTheme.colorScheme.error
        if (stale) Text(stringResource(Res.string.custom_stale), color = error)
        OutlinedTextField(label, { label = it }, Modifier.fillMaxWidth().testTag("customName").focusRequester(focus),
            label = { Text(stringResource(Res.string.custom_name)) }, singleLine = true,
            isError = duplicate || label.isNotEmpty() && !validName)
        if (duplicate) Text(stringResource(Res.string.custom_duplicate), color = error)
        else if (label.isNotEmpty() && !validName) Text(stringResource(Res.string.custom_invalid_name, CustomField.MAX_NAME), color = error)
        OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().testTag("customValue"),
            label = { Text(stringResource(Res.string.custom_value)) }, minLines = 2, maxLines = 6,
            isError = text.isNotEmpty() && !validValue)
        if (text.isNotEmpty() && !validValue) Text(stringResource(Res.string.custom_invalid_value, CustomField.MAX_VALUE), color = error)
        LaunchedEffect(focus) { focus.requestFocus() }
    }
}
