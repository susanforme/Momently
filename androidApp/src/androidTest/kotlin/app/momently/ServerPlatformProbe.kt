package app.momently

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import app.momently.data.servers.platformVault
import app.momently.media.ServerKind
import app.momently.media.ServerProfile
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking

/** Run via am instrument on a fresh, disposable emulator before the UI smoke test. */
class ServerPlatformProbe : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        var phase = "fresh-install"
        try {
            waitForIdleSync()
            check(!targetContext.getDatabasePath("momently.db").exists())
            phase = "keystore"
            verifyVault()
            phase = "work-manager"
            verifySchedule()
        } catch (failure: Throwable) {
            // Only expose the failing check and exception type to the CI log.
            finish(Activity.RESULT_CANCELED, Bundle().apply {
                putString("momently", "failed-$phase-${failure.javaClass.simpleName}")
            })
            return
        }
        finish(Activity.RESULT_OK, Bundle().apply { putString("momently", "passed") })
    }

    private fun verifyVault() = runBlocking {
        val profile = ServerProfile(
            UUID.randomUUID().toString(), ServerKind.JELLYFIN, "Temp", "https://media.invalid", "server", "user", "Alice",
        )
        val vault = platformVault(targetContext)
        check(vault.read(profile) == null)
        try {
            val first = UUID.randomUUID().toString()
            vault.write(profile, first)
            val reopened = platformVault(targetContext)
            check(reopened.read(profile) == first)
            check(reopened.read(profile.copy(baseUrl = "https://other.invalid")) == null)
            val second = UUID.randomUUID().toString()
            reopened.write(profile, second)
            check(vault.read(profile) == second)
        } finally {
            vault.delete(profile)
        }
        check(platformVault(targetContext).read(profile) == null)
    }

    private fun verifySchedule() {
        val manager = WorkManager.getInstance(targetContext)
        fun jobs() = manager.getWorkInfosForUniqueWork(WORK_NAME).get(15, TimeUnit.SECONDS)
        fun schedule(enabled: Boolean) = scheduleServerWork(targetContext, enabled).result.get(15, TimeUnit.SECONDS)
        check(jobs().isEmpty())
        try {
            schedule(true)
            val work = jobs().single()
            check(work.state == WorkInfo.State.ENQUEUED)
            check(work.constraints.requiredNetworkType == NetworkType.CONNECTED)
            check(work.periodicityInfo?.repeatIntervalMillis == TimeUnit.MINUTES.toMillis(15))
            schedule(true)
            check(jobs().single().id == work.id)
        } finally {
            schedule(false)
        }
        check(jobs().all { it.state == WorkInfo.State.CANCELLED })
    }
}
