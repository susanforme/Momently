package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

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
        StitchConfirmation(
            FeedbackAction(stringResource(Res.string.manage_move), "gameRemoveConfirm") { change(pending, true) },
            dismiss, stringResource(Res.string.manage_event_remove), busy = busy,
        ) {
            Text(listOf(owner.details.displayTitle, owner.storeLabels(), owner.details.platform, owner.details.edition,
                session.dateLabel(), mediaDuration(session.minutes.toLong(), DurationStyle.Exact))
                .filter { it.isNotBlank() }.distinct().joinToString(" · "))
            StitchAlert(stringResource(Res.string.manage_event_notice), FeedbackTone.Info)
            if (failed) StitchAlert(stringResource(Res.string.manage_failed), FeedbackTone.Error)
        }
    }
    undo?.let { item ->
        val timeout = feedbackTimeout(8000)
        LaunchedEffect(item, busy, failed, timeout) {
            if (!busy && !failed) {
                delay(timeout)
                undo = null
            }
        }
        val alignment = if (LocalShellCompact.current) Alignment.BottomCenter else Alignment.BottomEnd
        Box(Modifier.fillMaxSize().padding(12.dp), contentAlignment = alignment) {
            StitchToast(stringResource(if (failed) Res.string.manage_failed else Res.string.manage_event_removed),
                if (failed) FeedbackTone.Error else FeedbackTone.Success, "gameRemoveToast", { undo = null },
                enabled = !busy, actions = listOf(
                    FeedbackAction(stringResource(Res.string.manage_undo), "gameRemoveUndo") { change(item, false) },
                ))
        }
    }
}
