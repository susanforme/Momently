package app.momently

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import org.jetbrains.compose.resources.stringResource

/** Shared by the foreground timer, Android worker and iOS background grants. */
suspend fun BackupVault.runScheduledChecks() {
    // A short background grant should be spent on a due backup before optional polling.
    currentCoroutineContext().ensureActive()
    val backupFailure = try {
        runIfDue()
        null
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        failure
    }
    currentCoroutineContext().ensureActive()
    try {
        (this as? DeviceWatch)?.checkSavedSync()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // The backup result determines platform retries. The watch has its own backoff.
    }
    currentCoroutineContext().ensureActive()
    if (backupFailure != null) throw backupFailure
}

@Composable
internal fun DeviceWatchSettings(watch: DeviceWatch, refresh: Int, idle: Boolean, change: (Boolean) -> Unit) {
    var status by remember(watch, refresh) { mutableStateOf<DeviceWatchStatus?>(null) }
    var failed by remember(watch, refresh) { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(watch, refresh, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (isActive) {
                try {
                    status = watch.watchStatus()
                    failed = false
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    failed = true
                }
                delay(5_000)
            }
        }
    }
    if (failed) Text(stringResource(Res.string.vault_error), color = MaterialTheme.colorScheme.error)
    val state = status
    if (!failed && state == null) return
    if (!failed && state?.enabled == true) {
        if (state.changed) {
            Text(stringResource(Res.string.watch_changed),
                Modifier.testTag("watchChanged").semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.primary)
        }
        state.retryAt?.let {
            Text(stringResource(Res.string.watch_retry, vaultDate(it)), color = MaterialTheme.colorScheme.error)
        } ?: state.checkedAt?.let {
            Text(stringResource(Res.string.watch_checked, vaultDate(it)), style = MaterialTheme.typography.bodySmall)
        }
    }
    // When status is unreadable the only safe action is revocation.
    val stop = failed || state?.enabled == true
    StitchTextButton({ change(!stop) }, Modifier.testTag("watchToggle"), enabled = idle) {
        Text(stringResource(if (stop) Res.string.watch_disable else Res.string.watch_enable))
    }
}
