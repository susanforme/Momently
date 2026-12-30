package app.momently

import app.momently.data.openMediaLibrary
import app.momently.data.servers.platformVault
import app.momently.data.servers.runServerWorker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One instance per iOS background grant. The launch and completion callbacks run on the main queue. */
class IosSyncTask {
    private val scope = CoroutineScope(Dispatchers.Main.immediate)
    // The OS grant came from a scheduled check. If the grant expires before the database
    // opens, preserve the next request until a successful read proves all accounts opted out.
    var scheduled = true
        private set
    var success = false
        private set

    fun start(onCompletion: () -> Unit) {
        // Enter the finally block even when expiration races the first dispatch.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                withContext(Dispatchers.IO) {
                    val library = openMediaLibrary()
                    try {
                        val store = library.servers
                        scheduled = store.profiles.first().any { store.status(it.id).options.intervalMinutes > 0 }
                        if (scheduled) scheduled = runServerWorker(library, platformVault())
                    } finally {
                        library.close()
                    }
                }
                success = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Report failure to iOS without exposing network, database or Keychain details.
            } finally {
                onCompletion()
            }
        }
    }

    fun cancel() = scope.cancel()
}
