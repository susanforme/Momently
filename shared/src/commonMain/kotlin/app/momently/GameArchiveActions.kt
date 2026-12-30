package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun ArchivePlatformDialog(
    library: GameLibrary, game: Game, games: List<Game>, archive: GameArchive,
    relations: List<GameRelation>, dismiss: () -> Unit,
) {
    val linked = relations.mapNotNull { it.otherId(game.id) }.toSet()
    val canLink = games.any { it.id != game.id && it.id !in linked }
    var create by rememberSaveable { mutableStateOf<Boolean?>(if (canLink) null else true) }
    when (create) {
        null -> AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(stringResource(Res.string.archive_platform_add)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ create = true }, Modifier.fillMaxWidth().testTag("gameArchiveCreate"), shape = PanelShape) {
                        Text(stringResource(Res.string.archive_create))
                    }
                    OutlinedButton({ create = false }, Modifier.fillMaxWidth().testTag("gameArchiveLink"), shape = PanelShape) {
                        Text(stringResource(Res.string.archive_existing))
                    }
                }
            },
            confirmButton = { TextButton(dismiss) { Text(stringResource(Res.string.cancel_label)) } },
        )
        false -> LinkGameDialog(library, game, games, linked, dismiss)
        true -> {
            var platform by rememberSaveable { mutableStateOf("") }
            var edition by rememberSaveable { mutableStateOf("") }
            val duplicate = platform.isNotBlank() && archive.platforms.any { p ->
                p.name.equals(archivePlatformName(platform), true) &&
                    p.games.any { it.details.edition.trim().equals(edition.trim(), true) }
            }
            EntryDialog(
                stringResource(Res.string.archive_create), platform.isNotBlank() || edition.isNotBlank(),
                platform.isNotBlank() && !duplicate, dismiss, onSave = { library.addPlatform(game.id, platform, edition) },
            ) {
                Text(game.details.title, style = MaterialTheme.typography.titleMedium)
                Text(stringResource(Res.string.archive_new_hint))
                OutlinedTextField(platform, { platform = it }, Modifier.fillMaxWidth().testTag("gameArchivePlatform"),
                    label = { Text(stringResource(Res.string.archive_device)) }, singleLine = true)
                OutlinedTextField(edition, { edition = it }, Modifier.fillMaxWidth().testTag("gameArchiveEdition"),
                    label = { Text(stringResource(Res.string.game_edition)) }, singleLine = true, isError = duplicate)
                if (duplicate) Text(stringResource(Res.string.archive_duplicate), color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
internal fun ArchiveRemoval(management: LibraryManagement, pending: Pair<Game, GameSession>?, dismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var undo by remember { mutableStateOf<Pair<Game, GameSession>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember(pending) { mutableStateOf(false) }
    fun change(item: Pair<Game, GameSession>, remove: Boolean) {
        if (busy) return
        busy = true
        failed = false
        scope.launch {
            try {
                val ref = MediaRef(MediaKind.GAME, item.first.id)
                if (remove) management.trashEvent(ref, item.second.id)
                else management.restoreEvent(ref, item.second.id)
                undo = if (remove) item else null
                dismiss()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            } finally {
                busy = false
            }
        }
    }
    if (pending != null) {
        val (owner, session) = pending
        AlertDialog(
            onDismissRequest = { if (!busy) dismiss() },
            title = { Text(stringResource(Res.string.manage_event_remove)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(listOf(owner.details.title, owner.storeLabels(), owner.details.platform, owner.details.edition,
                        session.date.toString(), mediaDuration(session.minutes.toLong(), DurationStyle.Exact))
                        .filter { it.isNotBlank() }.distinct().joinToString(" · "))
                    Text(stringResource(Res.string.manage_event_notice))
                    if (failed) Text(stringResource(Res.string.manage_failed), color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = {
                Button({ change(pending, true) }, Modifier.testTag("gameRemoveConfirm"), enabled = !busy) {
                    Text(stringResource(Res.string.manage_move))
                }
            },
            dismissButton = { TextButton(dismiss, enabled = !busy) { Text(stringResource(Res.string.cancel_label)) } },
        )
    }
    undo?.let { item ->
        LaunchedEffect(item, busy, failed) {
            if (!busy && !failed) {
                delay(8000)
                undo = null
            }
        }
        Box(Modifier.fillMaxSize().padding(12.dp), contentAlignment = Alignment.BottomCenter) {
            Snackbar(Modifier.widthIn(max = 500.dp).semantics { liveRegion = LiveRegionMode.Polite },
                action = {
                    TextButton({ change(item, false) }, Modifier.testTag("gameRemoveUndo"), enabled = !busy) {
                        Text(stringResource(Res.string.manage_undo), color = MaterialTheme.colorScheme.inversePrimary)
                    }
                }, dismissAction = {
                    val label = stringResource(Res.string.metadata_close)
                    IconButton({ undo = null }, enabled = !busy) {
                        StitchIcon(Glyph.Close, Modifier.semantics { contentDescription = label })
                    }
                }) {
                Text(stringResource(if (failed) Res.string.manage_failed else Res.string.manage_event_removed))
            }
        }
    }
}
