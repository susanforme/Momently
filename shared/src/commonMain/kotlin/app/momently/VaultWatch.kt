package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.momently.media.VaultChanged
import app.momently.media.VaultReview
import app.momently.media.WorkIdentityConflict
import app.momently.resources.*
import kotlinx.coroutines.*
import org.jetbrains.compose.resources.stringResource

private const val INTERVAL = 30_000L

// Re-entering the foreground checks immediately. One check at a time, including during
// retries. Neither an outage nor a stale destination can authorize a merge.
internal suspend fun watchVaultReview(
    check: suspend () -> VaultReview?,
    offline: (Boolean) -> Unit,
    replace: (VaultReview?) -> Unit,
) {
    var wait = INTERVAL
    while (currentCoroutineContext().isActive) {
        val next = try {
            check()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: VaultChanged) {
            currentCoroutineContext().ensureActive()
            replace(null)
            return
        } catch (_: WorkIdentityConflict) {
            // A new version with contradictory IDs invalidates the review, even when still online.
            currentCoroutineContext().ensureActive()
            replace(null)
            return
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            offline(true)
            wait = (wait * 2).coerceAtMost(900_000L)
            delay(wait)
            continue
        }
        currentCoroutineContext().ensureActive()
        offline(false)
        if (next != null) {
            replace(next)
            return
        }
        wait = INTERVAL
        delay(wait)
    }
}

@Composable
internal fun VaultWatch(
    review: VaultReview, check: suspend () -> VaultReview?, idle: Boolean, replace: (VaultReview?) -> Unit,
) {
    var watching by remember { mutableStateOf(false) }
    var offline by remember(review) { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val update by rememberUpdatedState(replace)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("vaultWatch")
            .toggleable(watching, enabled = idle, role = Role.Switch) { watching = it },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Gap),
    ) {
        Text(stringResource(Res.string.vault_watch), Modifier.weight(1f))
        StitchSwitch(watching, onCheckedChange = null, enabled = idle)
    }
    if (watching) {
        if (offline) Text(stringResource(Res.string.vault_watch_retry),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
        LaunchedEffect(review, lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                watchVaultReview(check, { offline = it }) { if (watching) update(it) }
            }
        }
    }
}
