package app.momently

import app.momently.data.openMediaLibrary
import app.momently.data.servers.platformVault
import app.momently.data.servers.runServerWorker
import app.momently.media.VaultSchedule
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Only a deadline crosses into the OS scheduler. Zero explicitly cancels the backup lane. */
class IosBackupPlan internal constructor(schedule: VaultSchedule) {
    val nextMillis: Long = schedule.nextBackupAt(Clock.System.now().toEpochMilliseconds()) ?: 0
}

/** One instance per iOS background grant. The launch and completion callbacks run on the main queue. */
class IosSyncTask {
    private val scope = CoroutineScope(Dispatchers.Main.immediate)
    // An expired grant or inaccessible storage cannot prove that a schedule was disabled.
    var scheduled = true
        private set
    var backup: IosBackupPlan? = null
        private set
    var success = false
        private set

    fun start(onCompletion: () -> Unit) {
        // Enter the finally block even when expiration races the first dispatch.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                success = withContext(Dispatchers.IO) {
                    val library = openMediaLibrary()
                    try {
                        coroutineScope {
                            // Each check handles its own failures. Wait for both before closing the database.
                            val backupDone = async {
                                attempt {
                                    val vault = library.backup.vault
                                    if (vault != null) vault.runScheduledChecks()
                                    backup = IosBackupPlan(vault?.status() ?: VaultSchedule())
                                }
                            }
                            val serversDone = attempt {
                                val store = library.servers
                                scheduled = store.profiles.first().any { store.status(it.id).options.intervalMinutes > 0 }
                                if (scheduled) scheduled = runServerWorker(library, platformVault())
                            }
                            backupDone.await() && serversDone
                        }
                    } finally {
                        library.close()
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Report failure to iOS without exposing network, database or Keychain details.
            } finally {
                onCompletion()
            }
        }
    }

    private suspend fun attempt(action: suspend () -> Unit): Boolean = try {
        action()
        true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }

    fun cancel() = scope.cancel()
}
