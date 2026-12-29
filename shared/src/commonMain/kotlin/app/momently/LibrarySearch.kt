package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.momently.media.MediaHit
import app.momently.media.MediaKind
import app.momently.media.MediaLibrary
import app.momently.resources.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import org.jetbrains.compose.resources.stringResource

internal class OpenEntry(val id: String, val consumed: () -> Unit)

@Composable
internal fun MediaKind.label() = stringResource(
    when (this) {
        MediaKind.MOVIE -> Res.string.category_movie
        MediaKind.GAME -> Res.string.category_game
        MediaKind.SERIES -> Res.string.category_series
        MediaKind.MUSIC -> Res.string.category_music
    },
)

@Composable
internal fun LibrarySearch(library: MediaLibrary, dismiss: () -> Unit, open: (MediaHit) -> Unit) {
    var input by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    Dialog(onDismissRequest = dismiss) {
        Surface(Modifier.widthIn(max = 540.dp).imePadding(), shape = PanelShape) {
            Column(Modifier.padding(Gutter), verticalArrangement = Arrangement.spacedBy(Gap)) {
                OutlinedTextField(
                    input, { input = it }, Modifier.fillMaxWidth().focusRequester(focus).testTag("libraryQuery"),
                    singleLine = true, label = { Text(stringResource(Res.string.library_search)) },
                )
                LaunchedEffect(focus) { focus.requestFocus() }
                val term = input.trim()
                if (term.isEmpty()) {
                    Text(stringResource(Res.string.library_hint))
                } else key(term) {
                    val results = remember(library) {
                        flow {
                            delay(150)
                            emitAll(library.search(term))
                        }
                    }
                    Box(Modifier.weight(1f, fill = false).heightIn(max = 400.dp)) {
                        RecordFeed(results) { hits ->
                            if (hits.isEmpty()) Text(stringResource(Res.string.shelf_no_results))
                            LazyColumn {
                                items(hits, key = { "${it.kind}-${it.id}" }) { hit ->
                                    Surface(
                                        onClick = { open(hit) },
                                        modifier = Modifier.fillMaxWidth().testTag("hit-${hit.id}"),
                                        shape = PanelShape,
                                    ) {
                                        ListItem(
                                            headlineContent = { Text(hit.title) },
                                            supportingContent = {
                                                Text(listOf(hit.kind.label(), hit.subtitle)
                                                    .filter { it.isNotBlank() }.joinToString(" · "))
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                TextButton(dismiss) { Text(stringResource(Res.string.cancel_label)) }
            }
        }
    }
}
