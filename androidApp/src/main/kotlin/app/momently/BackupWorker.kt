package app.momently

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.Operation
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.momently.data.openMediaLibrary
import app.momently.media.VaultSchedule
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal const val BACKUP_WORK_NAME = "app.momently.scheduled-backup"

internal fun scheduleBackupWork(context: Context, schedule: VaultSchedule): Operation {
    val work = WorkManager.getInstance(context.applicationContext)
    val next = schedule.nextBackupAt(System.currentTimeMillis()) ?: return work.cancelUniqueWork(BACKUP_WORK_NAME)
    // Local backups work offline. The destination, passwords and tokens stay out of WorkManager.
    val request = PeriodicWorkRequestBuilder<BackupWorker>(schedule.hours.toLong(), TimeUnit.HOURS)
        .setNextScheduleTimeOverride(next)
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
        .build()
    return work.enqueueUniquePeriodicWork(BACKUP_WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
}

class BackupWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            val library = openMediaLibrary(applicationContext)
            try {
                val vault = library.backup.vault
                if (vault == null || vault.status().hours == 0) {
                    WorkManager.getInstance(applicationContext).cancelWorkById(id)
                } else {
                    vault.runScheduledChecks()
                }
            } finally {
                library.close()
            }
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Let normal periodic work resume after a bounded retry, even on a locked device.
            if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }
}
