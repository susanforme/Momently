package app.momently.data.vault

import android.content.Context
import app.momently.data.servers.AndroidVault

internal fun scheduleKey(context: Context): ScheduleKey {
    val app = context.applicationContext
    return DeviceScheduleKey { AndroidVault(app.noBackupFilesDir) }
}
