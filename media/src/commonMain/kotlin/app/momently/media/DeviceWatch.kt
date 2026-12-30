package app.momently.media

/** The saved backup plan and permission to check its sync pointer are independent. */
interface DeviceWatch {
    suspend fun watchStatus(): DeviceWatchStatus
    /** A null destination revokes consent, even when the device key is inaccessible. */
    suspend fun watchDestination(destination: VaultDestination?)
    suspend fun checkSavedSync()
}

data class DeviceWatchStatus(
    val enabled: Boolean = false,
    val changed: Boolean = false,
    val checkedAt: Long? = null,
    val retryAt: Long? = null,
)
