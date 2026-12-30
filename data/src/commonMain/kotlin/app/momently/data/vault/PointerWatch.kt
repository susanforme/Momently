package app.momently.data.vault

import app.momently.media.DeviceWatchStatus
import app.momently.media.VaultChanged
import kotlinx.serialization.Serializable

/** Persist the attempt window across process restarts, including failed background grants. */
@Serializable
internal data class PointerWatch(
    val enabled: Boolean = false,
    val attempted: Long? = null,
    val failures: Int = 0,
    val checked: Long? = null,
    val changedNamespace: String? = null,
    val previousAnchor: String? = null,
) {
    private val interval: Long
        get() = if (failures == 0) 60_000L else minOf(3_600_000L, 120_000L shl (failures - 1).coerceIn(0, 5))

    fun due(now: Long) = enabled && (attempted == null || now - attempted !in 0 until interval)

    fun failed(now: Long) = copy(attempted = now, failures = (failures + 1).coerceIn(1, 6))

    suspend fun checked(now: Long, versions: Versions, state: VaultStore): PointerWatch {
        val local = state.read("anchors/" + versions.namespace)?.decodeToString()
        if (local != null && versions.current == null) throw VaultChanged()
        val changed = versions.current != local
        return PointerWatch(true, now, checked = now,
            changedNamespace = versions.namespace.takeIf { changed }, previousAnchor = local.takeIf { changed })
    }

    suspend fun status(state: VaultStore): DeviceWatchStatus {
        // A confirmed merge may have advanced the anchor since this check. Never dismiss on preview.
        val pending = changedNamespace != null &&
            state.read("anchors/" + changedNamespace)?.decodeToString() == previousAnchor
        return DeviceWatchStatus(enabled, pending, checked, attempted?.takeIf { failures > 0 }?.plus(interval))
    }
}

// A saved backup always has a config. Missing storage is an outage, not a fresh empty vault.
internal class SyncPointerStore(private val delegate: VaultStore) : VaultStore {
    override suspend fun read(path: String): ByteArray? {
        require(path == "config" || path == "sync")
        val bytes = delegate.read(path)
        if (path == "config" && bytes == null) throw VaultChanged()
        return bytes
    }

    override suspend fun write(path: String, bytes: ByteArray, expected: ByteArray?) {
        error("Read-only sync check")
    }
}
