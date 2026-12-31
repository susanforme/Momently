package app.momently

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun GameArchivePersonalMedia(library: ScreenshotLibrary, gameId: String, gallery: (Screenshot?) -> Unit) {
    val scope = rememberCoroutineScope()
    var attempt by remember { mutableIntStateOf(0) }
    val result by remember(library, gameId, attempt) {
        library.list(gameId).map { Result.success(it) }.catch { emit(Result.failure(it)) }
    }.collectAsState(null)
    val shots = result?.getOrNull()
    var removing by remember { mutableStateOf<Screenshot?>(null) }
    var undo by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    fun change(id: String, restore: Boolean) {
        if (busy) return
        busy = true
        failed = false
        scope.launch {
            try {
                val entries = if (restore) library.removed() else library.list(gameId)
                check(entries.first().any { it.id == id && it.draft.gameId == gameId })
                if (restore) library.undo(setOf(id)) else library.remove(setOf(id))
                undo = if (restore) null else id
                removing = null
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { failed = true }
            finally { busy = false }
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                BoardHeading(stringResource(Res.string.personal_game_media))
                if (shots != null) Text(stringResource(Res.string.personal_game_images, shots.size),
                    Modifier.testTag("gamePersonalImageCount"), color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall)
            }
            StitchOutlinedButton({ gallery(null) }, Modifier.testTag("gamePersonalGallery").gameToolLauncher()
                .then(if (LocalShellCompact.current || layoutFontScale > 1f) Modifier else Modifier.height(32.dp)), enabled = !busy,
                shape = PanelShape, contentPadding = PaddingValues(horizontal = 12.dp)) {
                val empty = shots.isNullOrEmpty()
                StitchIcon(if (empty) Glyph.Plus else Glyph.Grid, Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(if (empty) Res.string.personal_game_add else Res.string.personal_game_manage),
                    style = MaterialTheme.typography.labelSmall)
            }
        }
        if (failed && removing == null) Text(stringResource(Res.string.shot_failed), color = MaterialTheme.colorScheme.error)
        undo?.let { id ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(Res.string.personal_game_removed), Modifier.weight(1f)
                    .semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium)
                StitchTextButton({ change(id, true) }, Modifier.testTag("gamePersonalUndo"), enabled = !busy) {
                    Text(stringResource(Res.string.manage_undo))
                }
            }
        }
        when {
            result == null -> BusyBar(Modifier.fillMaxWidth())
            shots == null -> {
                Text(stringResource(Res.string.shot_failed), color = MaterialTheme.colorScheme.error)
                StitchTextButton({ attempt++ }) { Text(stringResource(Res.string.library_retry)) }
            }
            shots.isNotEmpty() -> BoxWithConstraints(Modifier.fillMaxWidth()) {
                val width = when {
                    maxWidth >= 748.dp * layoutFontScale -> (maxWidth - 24.dp) / 3
                    maxWidth >= 500.dp * layoutFontScale -> (maxWidth - 12.dp) / 2
                    shots.size == 1 -> maxWidth
                    else -> maxWidth * .91f
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(shots, key = { it.id }) { shot ->
                        PersonalImage(Modifier.width(width), library, shot, !busy, { gallery(shot) }) {
                            failed = false
                            removing = shot
                        }
                    }
                }
            }
        }
    }
    removing?.let { shot ->
        val cancel = { if (!busy) { removing = null; failed = false } }
        StitchAlertDialog(onDismissRequest = cancel, title = { Text(stringResource(Res.string.manage_move)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(shot.draft.description.ifBlank { shot.draft.fileName }, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(stringResource(Res.string.shot_remove_note, 1))
                    if (failed) Text(stringResource(Res.string.shot_failed), color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = {
                StitchButton({ change(shot.id, false) }, Modifier.testTag("gamePersonalConfirm"), enabled = !busy) {
                    Text(stringResource(Res.string.manage_move))
                }
            },
            dismissButton = {
                StitchTextButton(cancel, Modifier.testTag("gamePersonalCancel"), enabled = !busy) {
                    Text(stringResource(Res.string.cancel_label))
                }
            })
    }
}

@Composable
private fun PersonalImage(
    modifier: Modifier, library: ScreenshotLibrary, shot: Screenshot, enabled: Boolean, preview: () -> Unit, remove: () -> Unit,
) {
    val draft = shot.draft
    val caption = draft.description.ifBlank { draft.fileName }
    val view = stringResource(Res.string.personal_game_preview, caption)
    val trash = stringResource(Res.string.personal_game_remove, caption)
    StitchArtworkCard(modifier) {
        ShotImage(shot.id, caption, Modifier.fillMaxWidth().aspectRatio(16f / 9)
            .testTag("gamePersonalImage-" + shot.id).clickable(enabled = enabled, onClickLabel = view, role = Role.Button, onClick = preview), crop = true) {
            library.thumbnail(shot.id, render = Artwork::previewBytes)?.thumbnail()
        }
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(caption, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val source = if (draft.source == "STEAM") "Steam" else stringResource(Res.string.personal_game_image)
                Text(listOfNotNull(source, draft.capturedAt?.take(10)).joinToString(" · "),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            StitchIconButton(preview, Modifier.semantics { contentDescription = view }, enabled) {
                StitchIcon(Glyph.Search, Modifier.size(18.dp))
            }
            StitchIconButton(remove, Modifier.testTag("gamePersonalRemove-" + shot.id)
                .semantics { contentDescription = trash }, enabled) {
                StitchIcon(Glyph.Trash, Modifier.size(18.dp))
            }
        }
    }
}
