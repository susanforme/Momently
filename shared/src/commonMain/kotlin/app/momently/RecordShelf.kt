package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun <T> RecordFeed(records: Flow<List<T>>, content: @Composable (List<T>) -> Unit) {
    var data by remember(records) { mutableStateOf<List<T>?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(records, attempt) {
        failed = false
        try {
            records.collect { data = it }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
    }
    Column(Modifier.fillMaxSize()) {
        if (failed) {
            Row(Modifier.padding(Gap), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(Res.string.shelf_load_error), Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                TextButton({ attempt++ }) { Text(stringResource(Res.string.load_again)) }
            }
        }
        val current = data
        if (current != null) content(current)
        else if (!failed) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
    }
}

private object EntryPage : NavigationEventInfo()

@Composable
internal fun <T : Any> RecordShelf(
    request: OpenEntry?,
    records: Flow<List<T>>,
    id: (T) -> String,
    title: (T) -> String,
    subtitle: @Composable (T) -> String,
    favorite: (T) -> Boolean,
    matches: (T, String) -> Boolean,
    addLabel: String,
    onAdd: () -> Unit,
    details: @Composable (T) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var favorites by rememberSaveable { mutableStateOf(false) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val search = remember { FocusRequester() }
    RecordFeed(records) { entries ->
        val filtered = remember(entries, query, favorites) {
            val term = query.trim()
            entries.filter { (!favorites || favorite(it)) && (term.isEmpty() || matches(it, term)) }
        }
        val listState = rememberLazyListState()
        val newest = entries.firstOrNull()?.let(id)
        var previous by rememberSaveable { mutableStateOf(newest) }
        LaunchedEffect(newest, request?.id) {
            if (request != null) {
                query = ""
                favorites = false
                selectedId = request.id
                previous = newest
                listState.requestScrollToItem(entries.indexOfFirst { id(it) == request.id }.coerceAtLeast(0))
                request.consumed()
            } else if (newest != previous && newest != null) {
                selectedId = newest
                previous = newest
            }
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= 840.dp
            val selected = entries.firstOrNull { id(it) == selectedId } ?: filtered.firstOrNull()?.takeIf { wide }
            val showList = wide || selected == null
            if (LocalNavigationEventDispatcherOwner.current != null) {
                NavigationBackHandler(
                    state = rememberNavigationEventState(EntryPage),
                    isBackEnabled = !showList,
                ) { selectedId = null }
            }
            if (entries.isEmpty()) {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Gutter),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Gutter, Alignment.CenterVertically),
                ) {
                    Brand()
                    Text(stringResource(Res.string.shelf_empty), style = MaterialTheme.typography.headlineSmall)
                    Text(stringResource(Res.string.shelf_empty_hint), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(onAdd, Modifier.testTag("addEntry").heightIn(min = 48.dp)) { Text(addLabel) }
                }
                return@BoxWithConstraints
            }
            Row(Modifier.fillMaxSize().onPreviewKeyEvent {
                when {
                    it.type != KeyEventType.KeyDown -> false
                    it.key == Key.Escape && !showList -> { selectedId = null; true }
                    showList && it.key == Key.F && (it.isCtrlPressed || it.isMetaPressed) -> {
                        search.requestFocus()
                        true
                    }
                    else -> false
                }
            }) {
                if (showList) {
                    Column(if (wide) Modifier.width(380.dp) else Modifier.fillMaxWidth()) {
                        Column(
                            Modifier.heightIn(max = this@BoxWithConstraints.maxHeight * 0.5f)
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = Gutter, vertical = Gap),
                        ) {
                            Brand()
                            OutlinedTextField(
                                query, { query = it; selectedId = null },
                                Modifier.fillMaxWidth().focusRequester(search).testTag("entrySearch"),
                                singleLine = true, label = { Text(stringResource(Res.string.shelf_search)) },
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                                FilterChip(!favorites, { favorites = false; selectedId = null },
                                    { Text(stringResource(Res.string.filter_all)) })
                                FilterChip(favorites, { favorites = true; selectedId = null },
                                    { Text(stringResource(Res.string.filter_favorites)) })
                            }
                        }
                        HorizontalDivider()
                        LazyColumn(Modifier.weight(1f), state = listState, contentPadding = PaddingValues(Gap)) {
                            if (filtered.isEmpty()) item {
                                Text(stringResource(Res.string.shelf_no_results))
                                TextButton({ query = ""; favorites = false; selectedId = null }) {
                                    Text(stringResource(Res.string.clear_filters))
                                }
                            }
                            items(filtered, key = id) { entry ->
                                val active = selected?.let(id) == id(entry)
                                Surface(
                                    selected = active, onClick = { selectedId = id(entry) },
                                    shape = PanelShape,
                                    color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                                ) {
                                    Column(Modifier.fillMaxWidth().padding(Gap)) {
                                        Text(title(entry), style = MaterialTheme.typography.titleMedium)
                                        val marker = if (favorite(entry)) stringResource(Res.string.favorite_label) else null
                                        Text(listOfNotNull(marker, subtitle(entry)).joinToString(" · "),
                                            style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                        Button(onAdd, Modifier.fillMaxWidth().padding(Gutter).testTag("addEntry").heightIn(min = 48.dp)) {
                            Text(addLabel)
                        }
                    }
                }
                if (wide) VerticalDivider()
                if (selected != null) key(id(selected)) {
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Gutter),
                        verticalArrangement = Arrangement.spacedBy(Gap),
                    ) {
                        if (!wide) TextButton({ selectedId = null }, Modifier.testTag("entryBack")) { Text(stringResource(Res.string.shelf_back)) }
                        Text(title(selected), style = MaterialTheme.typography.headlineLarge)
                        if (filtered.none { id(it) == id(selected) }) {
                            Text(stringResource(Res.string.filtered_out))
                            TextButton({ query = ""; favorites = false }) {
                                Text(stringResource(Res.string.clear_filters))
                            }
                        }
                        details(selected)
                    }
                }
            }
        }
    }
}

@Composable
internal fun EntryDialog(
    title: String,
    dirty: Boolean,
    valid: Boolean,
    onDismiss: () -> Unit,
    onSave: suspend () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    var discard by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun close() {
        when {
            saving -> return
            discard -> discard = false
            dirty -> discard = true
            else -> onDismiss()
        }
    }
    Dialog(onDismissRequest = ::close) {
        Surface(Modifier.widthIn(max = 500.dp).imePadding(), shape = PanelShape) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(Gutter),
                verticalArrangement = Arrangement.spacedBy(Gap)) {
                if (discard) {
                    Text(stringResource(Res.string.confirm_discard), style = MaterialTheme.typography.titleLarge)
                    Button({ discard = false }) { Text(stringResource(Res.string.continue_edit)) }
                    TextButton(onDismiss) { Text(stringResource(Res.string.discard)) }
                } else {
                    Text(title, style = MaterialTheme.typography.titleLarge)
                    content()
                    if (failed) Text(stringResource(Res.string.save_error), color = MaterialTheme.colorScheme.error)
                    if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
                    Button(
                        onClick = {
                            if (!saving && valid) {
                                saving = true
                                failed = false
                                scope.launch {
                                    try {
                                        onSave()
                                        onDismiss()
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        failed = true
                                    } finally {
                                        saving = false
                                    }
                                }
                            }
                        },
                        enabled = valid && !saving,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("saveEntry"),
                    ) { Text(stringResource(Res.string.save_local)) }
                    TextButton(::close, Modifier.fillMaxWidth(), enabled = !saving) {
                        Text(stringResource(Res.string.cancel_label))
                    }
                }
            }
        }
    }
}

@Composable
internal fun RatingField(value: String, onChange: (String) -> Unit) {
    val invalid = value.isNotBlank() && parseRating(value.trim()) == null
    OutlinedTextField(value, onChange, Modifier.fillMaxWidth(), singleLine = true, isError = invalid,
        label = { Text(stringResource(Res.string.rating_range)) })
    if (invalid) Text(stringResource(Res.string.rating_error), color = MaterialTheme.colorScheme.error)
}

@Composable
internal fun FavoriteField(value: Boolean, onChange: (Boolean) -> Unit) {
    FilterChip(value, { onChange(!value) }, { Text(stringResource(Res.string.filter_favorites)) })
}
