package app.momently

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private object ManagementPage : NavigationEventInfo()

private enum class ManagementChange(val label: StringResource) {
    Favorite(Res.string.manage_add_favorite),
    Unfavorite(Res.string.manage_remove_favorite),
    Tag(Res.string.manage_add_tag),
    Untag(Res.string.manage_remove_tag),
    Trash(Res.string.manage_move),
    Restore(Res.string.manage_restore),
}

private data class PreviewBatch(val change: ManagementChange, val entries: List<ManagedEntry>)

@Composable
internal fun ManagementScreen(management: LibraryManagement, initial: MediaKind?, onBack: () -> Unit) {
    var trash by rememberSaveable { mutableStateOf(false) }
    var kind by rememberSaveable { mutableStateOf(initial) }
    var query by rememberSaveable { mutableStateOf("") }
    var selected by remember(trash, kind, query) { mutableStateOf(emptySet<MediaRef>()) }
    var anchor by remember(trash, kind, query) { mutableStateOf<MediaRef?>(null) }
    var selectFiltered by remember { mutableStateOf<(() -> Unit)?>(null) }
    var editingQuery by remember { mutableStateOf(false) }
    val desktop = LocalDesktopWindow.current
    var preview by remember { mutableStateOf<PreviewBatch?>(null) }
    var updated by remember(trash, kind, query) { mutableIntStateOf(0) }
    SettingsNavigationGuard(selected.isNotEmpty() || preview != null)
    val compact = LocalShellCompact.current
    val margin = if (compact) 16.dp else 24.dp
    val list = rememberLazyListState()
    val backFocus = remember { FocusRequester() }
    val searchFocus = remember { FocusRequester() }
    val records = remember(management) { management.entries }
    val colors = MaterialTheme.colorScheme

    fun clearSelection() {
        selected = emptySet()
        anchor = null
    }

    fun back() {
        if (selected.isNotEmpty()) clearSelection() else onBack()
    }

    if (LocalNavigationEventDispatcherOwner.current != null) {
        NavigationBackHandler(rememberNavigationEventState(ManagementPage),
            isBackEnabled = preview == null, onBackCompleted = ::back)
    }
    LaunchedEffect(Unit) { backFocus.focusAfterLayout() }
    LaunchedEffect(trash, kind, query) { list.requestScrollToItem(0) }
    Box(Modifier.fillMaxSize().imePadding().onPreviewKeyEvent {
        if (preview != null || it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when {
            it.key == Key.Escape -> back()
            it.key == Key.F && (it.isCtrlPressed || it.isMetaPressed) -> searchFocus.requestFocus()
            desktop != null && !editingQuery && it.key == Key.A && (it.isCtrlPressed || it.isMetaPressed) &&
                !it.isAltPressed && !it.isShiftPressed -> selectFiltered?.invoke()
            else -> return@onPreviewKeyEvent false
        }
        true
    }, contentAlignment = Alignment.TopStart) {
        Column(Modifier.fillMaxSize()) {
            if (initial == null) {
                SettingsDetailHeader(
                    stringResource(Res.string.manage_title),
                    stringResource(if (selected.isEmpty()) Res.string.server_back else Res.string.server_up),
                    ::back, Modifier.focusRequester(backFocus).testTag("manageBack"),
                )
            } else Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                val label = stringResource(Res.string.server_up)
                IconButton(::back, Modifier.focusRequester(backFocus).testTag("manageBack")
                    .semantics { contentDescription = label }) { StitchIcon(Glyph.Back) }
                Text(stringResource(Res.string.manage_title), Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleLarge)
            }
            if (initial != null) HorizontalDivider()
            RecordFeed(records) { entries ->
                val rows = remember(entries, trash, kind, query) {
                    val term = query.trim()
                    entries.filter { row ->
                        row.trashed == trash && (kind == null || row.ref.kind == kind) &&
                            (term.isEmpty() || row.title.contains(term, ignoreCase = true) ||
                                row.detail.contains(term, ignoreCase = true) ||
                                row.tags.any { it.contains(term, ignoreCase = true) })
                    }
                }
                val chosen = remember(rows, selected) { rows.filter { it.ref in selected } }
                val all = rows.isNotEmpty() && rows.size == chosen.size
                fun selectAll() {
                    if (rows.isEmpty()) return
                    updated = 0
                    anchor = null
                    selected = rows.mapTo(mutableSetOf()) { it.ref }
                }
                if (desktop != null) {
                    // The header remains keyboard-accessible even while the list loads.
                    DisposableEffect(rows, trash, kind, query) {
                        selectFiltered = ::selectAll
                        onDispose { selectFiltered = null }
                    }
                }
                Column(Modifier.fillMaxWidth().padding(horizontal = margin, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(false, true).forEach { bin ->
                            val label = stringResource(if (bin) Res.string.manage_trash else Res.string.manage_library)
                            FilterChip(trash == bin, { trash = bin },
                                label = { Text(label) }, shape = MaterialTheme.shapes.large,
                                modifier = Modifier.testTag(if (bin) "manageTrash" else "manageLibrary"))
                        }
                        Box {
                            var menu by remember { mutableStateOf(false) }
                            TextButton({ menu = true }, Modifier.testTag("manageKind")) {
                                StitchIcon(Glyph.Filter, Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(kind?.label() ?: stringResource(Res.string.manage_all_kinds))
                            }
                            DropdownMenu(menu, { menu = false }) {
                                for (option in listOf(null) + MediaKind.entries) {
                                    DropdownMenuItem(
                                        text = { Text(option?.label() ?: stringResource(Res.string.manage_all_kinds)) },
                                        onClick = { menu = false; kind = option },
                                        modifier = Modifier.testTag("manageKind-" + (option?.name ?: "all")),
                                    )
                                }
                            }
                        }
                    }
                    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().focusRequester(searchFocus)
                        .onFocusChanged { editingQuery = it.isFocused }.testTag("manageQuery"),
                        singleLine = true, shape = PanelShape,
                        leadingIcon = { StitchIcon(Glyph.Search) }, label = { Text(stringResource(Res.string.manage_query)) })
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = margin), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(Res.string.manage_count, chosen.size, rows.size), Modifier.weight(1f),
                        style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                    if (!compact && desktop != null && rows.isNotEmpty()) {
                        Text(stringResource(Res.string.manage_shortcuts,
                            if (desktop.platform == DesktopPlatform.Mac) "⌘A" else "Ctrl+A"),
                            Modifier.padding(end = 12.dp).widthIn(max = 380.dp),
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                    TextButton({ if (all) clearSelection() else selectAll() },
                        Modifier.testTag("manageAll"), enabled = rows.isNotEmpty()) {
                        Text(stringResource(if (all) Res.string.manage_clear else Res.string.manage_all))
                    }
                }
                HorizontalDivider()
                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    if (rows.isEmpty()) {
                        Text(stringResource(when {
                            query.isNotBlank() -> Res.string.no_match
                            trash && kind == null -> Res.string.manage_empty_trash
                            else -> Res.string.manage_empty
                        }), color = colors.onSurfaceVariant, modifier = Modifier.testTag("manageEmpty"))
                    } else LazyColumn(Modifier.fillMaxSize().testTag("manageRows"), state = list) {
                        items(rows, key = { it.ref.kind.name + ":" + it.ref.id }) { row ->
                            ManagedRow(row, row.ref in selected, chosen, { preview = it }) { checked, extend ->
                                updated = 0
                                val start = if (extend && anchor != null) rows.indexOfFirst { it.ref == anchor } else -1
                                if (start >= 0) {
                                    val end = rows.indexOfFirst { it.ref == row.ref }
                                    val range = rows.subList(minOf(start, end), maxOf(start, end) + 1)
                                    selected = selected + range.map { it.ref }
                                } else {
                                    selected = if (checked) selected + row.ref else selected - row.ref
                                    anchor = row.ref.takeIf { checked }
                                }
                            }
                            HorizontalDivider()
                        }
                    }
                }
                if (chosen.isNotEmpty()) {
                    HorizontalDivider()
                    BatchActions(chosen, trash) { preview = PreviewBatch(it, chosen) }
                } else if (updated > 0) {
                    Text(stringResource(Res.string.manage_done, updated),
                        Modifier.padding(margin).testTag("manageDone").semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.bodyMedium)
                }
                preview?.let { batch ->
                    BatchConfirmation(batch, entries, management, { preview = null }) {
                        if (batch.entries.any { it.ref in selected }) clearSelection()
                        updated = batch.entries.size
                        preview = null
                    }
                }
            }
        }
    }
}

@Composable
private fun ManagedRow(
    row: ManagedEntry, checked: Boolean, chosen: List<ManagedEntry>,
    preview: (PreviewBatch) -> Unit, select: (Boolean, Boolean) -> Unit,
) {
    if (LocalDesktopWindow.current == null) {
        ManagedRowContent(row, checked, Modifier) { select(it, false) }
        return
    }
    val focus = remember { FocusRequester() }
    var shiftClick by remember { mutableStateOf(false) }
    var offset by remember { mutableStateOf(DpOffset.Zero) }
    var targets by remember { mutableStateOf<List<ManagedEntry>?>(null) }
    // A context action on an unchecked row must never affect a different selection.
    val scope by rememberUpdatedState(if (checked) chosen else listOf(row))
    val input = Modifier.focusRequester(focus).onPreviewKeyEvent {
        if (!it.isShiftPressed) return@onPreviewKeyEvent false
        when (it.key) {
            Key.Spacebar -> if (it.type == KeyEventType.KeyDown) select(true, true)
            Key.F10 -> if (it.type == KeyEventType.KeyDown) {
                offset = DpOffset.Zero
                targets = scope
            }
            else -> return@onPreviewKeyEvent false
        }
        true
    }.pointerInput(row.ref) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type != PointerEventType.Press) continue
                val point = event.changes.first()
                shiftClick = false
                if (event.buttons.isSecondaryPressed) {
                    event.changes.forEach { it.consume() }
                    focus.requestFocus()
                    offset = DpOffset(point.position.x.toDp(), (point.position.y - size.height).toDp())
                    targets = scope
                } else if (event.buttons.isPrimaryPressed) {
                    focus.requestFocus()
                    shiftClick = event.keyboardModifiers.isShiftPressed
                }
            }
        }
    }
    Box {
        ManagedRowContent(row, checked, input) {
            select(it, shiftClick)
            shiftClick = false
        }
        targets?.let { items ->
            DropdownMenu(true, { targets = null }, offset = offset) {
                Text(if (items.size == 1) stringResource(Res.string.manage_single_target, items.single().title)
                    else stringResource(Res.string.manage_context_count, items.size),
                    Modifier.widthIn(max = 256.dp).padding(horizontal = 16.dp, vertical = 8.dp)
                        .testTag("manageContextScope"),
                    maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
                HorizontalDivider()
                val actions = if (row.trashed) listOf(ManagementChange.Restore)
                    else libraryActions(items) + ManagementChange.Trash
                for (action in actions) {
                    DropdownMenuItem(text = {
                        Text(stringResource(action.label),
                            color = if (action == ManagementChange.Trash) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.onSurface)
                    }, onClick = {
                        targets = null
                        preview(PreviewBatch(action, items))
                    }, modifier = Modifier.testTag("manageContext" + action.name))
                }
            }
        }
    }
}

@Composable
private fun ManagedRowContent(row: ManagedEntry, checked: Boolean, input: Modifier, select: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(input.fillMaxWidth().testTag("manage-" + row.ref.id)
        .background(if (checked) colors.surfaceContainerLow else colors.surfaceContainerLowest)
        .toggleable(checked, role = Role.Checkbox, onValueChange = select)
        .padding(horizontal = if (LocalShellCompact.current) 16.dp else 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Checkbox(checked, null)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(row.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(listOf(row.ref.kind.label(), row.detail).filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            if (row.tags.isNotEmpty()) Text(row.tags.sorted().joinToString("  ") { "#$it" },
                style = MaterialTheme.typography.labelMedium, color = colors.tertiary)
        }
        if (row.favorite) {
            val favorite = stringResource(Res.string.favorite_label)
            StitchIcon(Glyph.Heart, Modifier.semantics { contentDescription = favorite }, colors.error)
        }
    }
}

private fun libraryActions(chosen: List<ManagedEntry>) = buildList {
    if (chosen.any { !it.favorite }) add(ManagementChange.Favorite)
    if (chosen.any { it.favorite }) add(ManagementChange.Unfavorite)
    add(ManagementChange.Tag)
    if (chosen.any { it.tags.isNotEmpty() }) add(ManagementChange.Untag)
}

@Composable
private fun BatchActions(chosen: List<ManagedEntry>, trash: Boolean, choose: (ManagementChange) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
        if (!trash) Box {
            OutlinedButton({ menu = true }, Modifier.testTag("manageActions"), shape = PanelShape) {
                Text(stringResource(Res.string.manage_actions))
            }
            DropdownMenu(menu, { menu = false }) {
                for (action in libraryActions(chosen)) {
                    DropdownMenuItem(text = { Text(stringResource(action.label)) },
                        onClick = { menu = false; choose(action) }, modifier = Modifier.testTag("manage" + action.name))
                }
            }
        }
        val change = if (trash) ManagementChange.Restore else ManagementChange.Trash
        Button({ choose(change) }, Modifier.testTag(if (trash) "manageRestore" else "manageMove"), shape = PanelShape,
            colors = ButtonDefaults.buttonColors(containerColor = if (trash) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.error)) {
            Text(stringResource(change.label))
        }
    }
}

@Composable
private fun BatchConfirmation(
    batch: PreviewBatch, entries: List<ManagedEntry>, management: LibraryManagement,
    cancel: () -> Unit, done: () -> Unit,
) {
    val change = batch.change
    val chosen = batch.entries
    val refs = remember(batch) { chosen.mapTo(mutableSetOf()) { it.ref } }
    val names = remember(batch, entries) {
        (if (change == ManagementChange.Untag) chosen else entries.filterNot { it.trashed })
            .flatMap { it.tags }.distinct().sorted()
    }
    var tag by remember { mutableStateOf("") }
    val name = tag.trim()
    val valid = when (change) {
        ManagementChange.Tag -> name.isNotBlank() && tag.length <= MAX_TAG_LENGTH && tag.none { it.isISOControl() } &&
            chosen.any { name !in it.tags }
        ManagementChange.Untag -> name in names
        else -> true
    }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun confirm() {
        if (busy || !valid) return
        busy = true
        failed = false
        scope.launch {
            try {
                when (change) {
                    ManagementChange.Favorite, ManagementChange.Unfavorite -> management.setFavorite(refs, change == ManagementChange.Favorite)
                    ManagementChange.Tag -> management.addTag(refs, name)
                    ManagementChange.Untag -> management.removeTag(refs, name)
                    ManagementChange.Trash -> management.trash(refs)
                    ManagementChange.Restore -> management.restore(refs)
                }
                done()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            } finally {
                busy = false
            }
        }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) cancel() },
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        title = { Text(stringResource(change.label), style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val events = chosen.sumOf { it.events }
                Text(when (change) {
                    ManagementChange.Trash -> stringResource(Res.string.manage_move_note, chosen.size, events)
                    ManagementChange.Restore -> stringResource(Res.string.manage_restore_note, chosen.size, events)
                    else -> stringResource(Res.string.manage_other_note, chosen.size)
                })
                Column(Modifier.clip(PanelShape).background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    chosen.take(4).forEach { row ->
                        Text(row.ref.kind.label() + " · " + row.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    if (chosen.size > 4) Text(stringResource(Res.string.manage_more, chosen.size - 4))
                }
                if (change == ManagementChange.Tag || change == ManagementChange.Untag) {
                    OutlinedTextField(tag, { tag = it }, Modifier.fillMaxWidth().testTag("manageTagName"),
                        enabled = !busy, singleLine = true, label = { Text(stringResource(Res.string.manage_tag)) },
                        supportingText = { Text(stringResource(Res.string.manage_tag_hint, MAX_TAG_LENGTH)) })
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        names.filter { it.contains(name, ignoreCase = true) }.take(12).forEach { candidate ->
                            FilterChip(candidate == name, { tag = candidate }, enabled = !busy, label = { Text(candidate) })
                        }
                    }
                }
                if (failed) Text(stringResource(Res.string.manage_failed),
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            Button(::confirm, Modifier.testTag("manageConfirm"), enabled = !busy && valid, shape = PanelShape) {
                Text(stringResource(Res.string.manage_confirm))
            }
        },
        dismissButton = {
            TextButton(cancel, Modifier.testTag("manageCancel"), enabled = !busy) {
                Text(stringResource(Res.string.cancel_label))
            }
        },
    )
}
