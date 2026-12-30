package app.momently

import android.app.Activity
import android.app.Instrumentation
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import app.momently.data.servers.platformVault
import app.momently.data.openMediaLibrary
import app.momently.media.VaultSettings
import app.momently.media.ServerKind
import app.momently.media.ServerProfile
import app.momently.media.VaultSchedule
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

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
            phase = "documents"
            verifyDocumentRequests()
            phase = "settings"
            val settings = appPermissionsIntent(targetContext.packageName)
            check(settings.action == Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            check(settings.dataString == "package:${targetContext.packageName}")
            phase = "keystore"
            verifyVault()
            phase = "work-manager"
            verifySchedule()
            phase = "encrypted-backup"
            verifyBackup()
        } catch (failure: Throwable) {
            // Only expose the failing check and exception type to the CI log.
            finish(Activity.RESULT_CANCELED, Bundle().apply {
                putString("momently", "failed-$phase-${failure.javaClass.simpleName}")
            })
            return
        }
        finish(Activity.RESULT_OK, Bundle().apply { putString("momently", "passed") })
    }

    private fun verifyDocumentRequests() = runBlocking {
        withContext(Dispatchers.Main.immediate) {
            val requests = DocumentRequests()
            val old = Uri.parse("content://example.invalid/old")
            val fresh = Uri.parse("content://example.invalid/fresh")
            val first = async(start = CoroutineStart.UNDISPATCHED) { requests.pick {} }
            first.cancelAndJoin()
            var launched = false
            check(runCatching { requests.pick { launched = true; requests.deliver(fresh) } }.isFailure)
            check(!launched)
            requests.deliver(old)
            check(requests.pick { requests.deliver(fresh) } == fresh)
            check(requests.pick { requests.deliver(null) } == null)
            check(runCatching { requests.pick { requests.deliver(Uri.parse("file:///example")) } }.isFailure)
            check(runCatching { requests.pick { error("Unavailable") } }.isFailure)
            val waiting = async(start = CoroutineStart.UNDISPATCHED) { requests.pick {} }
            requests.close()
            waiting.join()
            check(waiting.isCancelled)
        }
        val bytes = byteArrayOf(1, 2, 3)
        check(readDocument(bytes.inputStream(), 3).contentEquals(bytes))
        check(runCatching { readDocument(bytes.inputStream(), 2) }.isFailure)
        check(runCatching { readDocument(byteArrayOf().inputStream(), 3) }.isFailure)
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
            check(reopened.read(profile.copy(userId = "other")) == null)
            check(reopened.read(profile.copy(serverId = "other")) == null)
            check(reopened.read(profile.copy(kind = ServerKind.EMBY)) == null)
            check(reopened.read(profile.copy(id = UUID.randomUUID().toString())) == null)
            val second = UUID.randomUUID().toString()
            reopened.write(profile, second)
            check(vault.read(profile) == second)
        } finally {
            vault.delete(profile)
        }
        check(platformVault(targetContext).read(profile) == null)
    }

    private fun verifyBackup() = runBlocking {
        val library = openMediaLibrary(targetContext)
        try {
            val protection = checkNotNull(library.backup.protection)
            // Independent UTF-8 PBKDF2 and AES-GCM fixture. Android must read desktop exports.
            val text = """{"format":"Momently.Encrypted.1","salt":"vCxgy1LaFWSYHCZX74uMQg==","ciphertext":"i358+xQbccmR4KsRMjKnp5ZUu6tOOmwjQaEtSDQkMrWDlhsjGhi8NenjJSJ7pNcSLO0="}"""
            check(protection.decrypt(text, "山海之间 · Momently") == """{"title":"电影🎬"}""")
            val vault = checkNotNull(library.backup.vault)
            val config = VaultSettings(location = "probe", password = UUID.randomUUID().toString())
            vault.schedule(config, 24)
            check(vault.status().hours == 24)
            val version = vault.history(config).single()
            check(vault.restore(config, version).summary.movies == 0)
            vault.schedule(VaultSettings(), 0)
            check(vault.status().hours == 0)
        } finally {
            library.close()
        }
    }

    private fun verifySchedule() {
        val manager = WorkManager.getInstance(targetContext)
        fun jobs() = manager.getWorkInfosForUniqueWork(WORK_NAME).get(15, TimeUnit.SECONDS)
        fun schedule(enabled: Boolean) = scheduleServerWork(targetContext, enabled).result.get(15, TimeUnit.SECONDS)
        fun backupJobs() = manager.getWorkInfosForUniqueWork(BACKUP_WORK_NAME).get(15, TimeUnit.SECONDS)
        fun backup(hours: Int) = scheduleBackupWork(targetContext, VaultSchedule(hours, System.currentTimeMillis()))
            .result.get(15, TimeUnit.SECONDS)
        check(jobs().isEmpty() && backupJobs().isEmpty())
        try {
            schedule(true)
            val work = jobs().single()
            check(work.state == WorkInfo.State.ENQUEUED)
            check(work.constraints.requiredNetworkType == NetworkType.CONNECTED)
            check(work.periodicityInfo?.repeatIntervalMillis == TimeUnit.MINUTES.toMillis(15))
            schedule(true)
            check(jobs().single().id == work.id)
            backup(6)
            val periodic = backupJobs().single()
            check(periodic.state == WorkInfo.State.ENQUEUED)
            check(periodic.constraints.requiredNetworkType == NetworkType.NOT_REQUIRED)
            check(periodic.periodicityInfo?.repeatIntervalMillis == TimeUnit.HOURS.toMillis(6))
            backup(24)
            val updated = backupJobs().single()
            check(updated.id == periodic.id && updated.periodicityInfo?.repeatIntervalMillis == TimeUnit.DAYS.toMillis(1))
            check(jobs().single().id == work.id && jobs().single().state == WorkInfo.State.ENQUEUED)
            schedule(false)
            check(backupJobs().single().state == WorkInfo.State.ENQUEUED)
        } finally {
            schedule(false)
            backup(0)
        }
        check(jobs().all { it.state == WorkInfo.State.CANCELLED })
        check(backupJobs().all { it.state == WorkInfo.State.CANCELLED })
    }
}
