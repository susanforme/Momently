package app.momently

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.momently.media.SEARCH_HISTORY_LIMIT
import app.momently.media.SearchHistory
import app.momently.media.SearchHistoryStore
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

internal class SearchHistoryActions(
    private val store: SearchHistoryStore,
    private val scope: CoroutineScope,
) {
    var snapshot by mutableStateOf<SearchHistory?>(null)
    var readFailed by mutableStateOf(false)
    var retry by mutableIntStateOf(0)
    var busy by mutableStateOf(false)
    var feedback by mutableStateOf<StringResource?>(null)

    fun change(action: suspend SearchHistoryStore.() -> Unit) {
        if (busy) return
        busy = true
        feedback = null
        scope.launch {
            try {
                store.action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                feedback = Res.string.search_history_error
            } finally {
                busy = false
            }
        }
    }

    fun confirm(query: String, navigate: (() -> Unit)? = null) {
        if (snapshot?.enabled != true || readFailed || busy || query.isBlank()) {
            navigate?.invoke()
            return
        }
        // Write before navigation disposes this screen. A failed write must not block opening the hit.
        busy = true
        scope.launch {
            try {
                feedback = if (store.record(query)) Res.string.search_history_saved else Res.string.search_history_skipped
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                feedback = Res.string.search_history_error
            } finally {
                busy = false
            }
            navigate?.invoke()
        }
    }
}

@Composable
internal fun rememberSearchHistory(store: SearchHistoryStore): SearchHistoryActions {
    val scope = rememberCoroutineScope()
    val actions = remember(store) { SearchHistoryActions(store, scope) }
    LaunchedEffect(store, actions.retry) {
        actions.readFailed = false
        try {
            store.history.collect { actions.snapshot = it }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            actions.snapshot = null
            actions.readFailed = true
        }
    }
    return actions
}

@Composable
internal fun SearchHistoryButtons(actions: SearchHistoryActions, query: String, fill: (String) -> Unit) {
    var showing by remember(actions) { mutableStateOf(false) }
    LaunchedEffect(query) { actions.feedback = null }
    if (actions.snapshot?.enabled == true && query.isNotBlank()) {
        ShellButton(Glyph.Check, stringResource(Res.string.search_history_confirm), "confirmSearch") {
            actions.confirm(query)
        }
    }
    ShellButton(Glyph.Clock, stringResource(Res.string.search_history), "searchHistory") {
        actions.feedback = null
        showing = true
    }
    if (showing) {
        SearchHistoryDialog(actions, query, { showing = false }) {
            showing = false
            fill(it)
        }
    }
}

@Composable
internal fun SearchHistoryNotice(message: StringResource) {
    Text(stringResource(message), Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("searchHistoryNotice"),
        style = MaterialTheme.typography.bodySmall,
        color = if (message == Res.string.search_history_error) MaterialTheme.colorScheme.error
            else MaterialTheme.colorScheme.onSurfaceVariant)
}

private enum class Purge { DISABLE, CLEAR }

@Composable
private fun SearchHistoryDialog(
    actions: SearchHistoryActions, query: String, dismiss: () -> Unit, fill: (String) -> Unit,
) {
    var purge by remember { mutableStateOf<Purge?>(null) }
    val state = actions.snapshot
    val pending = purge
    val active = !actions.busy
    val close = { if (active) { if (pending != null) purge = null else dismiss() } }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(Res.string.search_history)) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    actions.readFailed -> {
                        SearchHistoryNotice(Res.string.search_history_error)
                        TextButton({ actions.retry++ }) { Text(stringResource(Res.string.load_again)) }
                    }
                    state == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    pending != null -> Text(stringResource(
                        if (pending == Purge.DISABLE) Res.string.search_history_disable_prompt
                        else Res.string.search_history_clear_prompt))
                    else -> {
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("searchHistoryToggle")
                            .toggleable(state.enabled, enabled = active, role = Role.Switch) { enable ->
                                if (!enable && state.terms.isNotEmpty()) purge = Purge.DISABLE
                                else actions.change { setEnabled(enable) }
                            }, verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(Res.string.search_history_enable), Modifier.weight(1f))
                            Switch(state.enabled, onCheckedChange = null, enabled = active)
                        }
                        Text(stringResource(Res.string.search_history_help, SEARCH_HISTORY_LIMIT),
                            style = MaterialTheme.typography.bodySmall)
                        if (state.enabled) {
                            val matching = state.suggestions(query)
                            Text(stringResource(when {
                                state.terms.isEmpty() -> Res.string.search_history_empty
                                matching.isEmpty() -> Res.string.search_history_no_matches
                                query.isBlank() -> Res.string.search_history_recent
                                else -> Res.string.search_history_suggestions
                            }), style = MaterialTheme.typography.labelLarge)
                            matching.forEachIndexed { index, term ->
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(term, Modifier.weight(1f).testTag("suggestion-$index")
                                        .clickable(enabled = active, role = Role.Button) { fill(term) }
                                        .padding(vertical = 14.dp))
                                    ShellButton(Glyph.Close, stringResource(Res.string.search_history_remove, term),
                                        "forgetSuggestion-$index") { actions.change { remove(term) } }
                                }
                            }
                        }
                    }
                }
                actions.feedback?.let { SearchHistoryNotice(it) }
            }
        },
        dismissButton = {
            if (pending != null) {
                TextButton(close, Modifier.testTag("searchHistoryCancel"), enabled = active) {
                    Text(stringResource(Res.string.cancel_label))
                }
            } else if (!state?.terms.isNullOrEmpty()) {
                TextButton({ purge = Purge.CLEAR }, Modifier.testTag("searchHistoryClear"), enabled = active) {
                    Text(stringResource(Res.string.search_history_clear))
                }
            }
        },
        confirmButton = {
            if (pending == null) {
                TextButton(close, Modifier.testTag("searchHistoryClose"), enabled = active) {
                    Text(stringResource(Res.string.search_history_done))
                }
            } else {
                TextButton({
                    actions.change { if (pending == Purge.DISABLE) setEnabled(false) else clear() }
                    purge = null
                }, Modifier.testTag("searchHistoryPurge"), enabled = active) {
                    Text(stringResource(if (pending == Purge.DISABLE) Res.string.search_history_disable
                        else Res.string.search_history_clear))
                }
            }
        },
    )
}
