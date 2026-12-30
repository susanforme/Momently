package app.momently.data.vault

import app.momently.data.servers.desktopCredentialStore

internal fun scheduleKey(): ScheduleKey = DeviceScheduleKey(::desktopCredentialStore)
