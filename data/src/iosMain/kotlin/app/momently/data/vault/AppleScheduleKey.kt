package app.momently.data.vault

import app.momently.data.servers.AppleVault

internal fun scheduleKey(): ScheduleKey = DeviceScheduleKey { AppleVault() }
