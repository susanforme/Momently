package app.momently

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.Operation
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.momently.data.openMediaLibrary
import app.momently.data.servers.platformVault
import app.momently.data.servers.runServerWorker
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal const val WORK_NAME = "app.momently.scheduled-servers"
private const val INTERVAL_MINUTES = 15L

internal fun scheduleServerWork(context: Context, enabled: Boolean): Operation {
    val work = WorkManager.getInstance(context.applicationContext)
    if (!enabled) return work.cancelUniqueWork(WORK_NAME)
    // No credentials or account details go into WorkManager's persistent input data.
    val periodic = PeriodicWorkRequestBuilder<ServerSyncWorker>(INTERVAL_MINUTES, TimeUnit.MINUTES)
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .setInitialDelay(INTERVAL_MINUTES, TimeUnit.MINUTES)
        .build()
    return work.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, periodic)
}

class ServerSyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            val library = openMediaLibrary(applicationContext)
            val enabled = try {
                runServerWorker(library, platformVault(applicationContext))
            } finally {
                library.close()
            }
            if (!enabled) scheduleServerWork(applicationContext, false)
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Do not spin on a locked vault or log private network errors. Wait for the next period.
            Result.failure()
        }
    }
}
