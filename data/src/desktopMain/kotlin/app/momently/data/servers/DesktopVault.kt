package app.momently.data.servers

import com.sun.jna.Memory
import com.sun.jna.Platform
import com.sun.jna.Pointer

fun platformVault(): TokenVault = BoundVault(::desktopCredentialStore)

internal fun desktopCredentialStore(): VaultStore = when {
    Platform.isWindows() -> WindowsVault()
    Platform.isMac() -> MacVault()
    Platform.isLinux() -> LinuxVault()
    else -> error("No native vault")
}

internal fun <T> String.withSecretBytes(block: (Memory, Int) -> T): T {
    val bytes = encodeToByteArray()
    try {
        return Memory(bytes.size + 1L).use { memory ->
            memory.write(0, bytes, 0, bytes.size)
            memory.setByte(bytes.size.toLong(), 0)
            try { block(memory, bytes.size) } finally { memory.clear() }
        }
    } finally {
        bytes.fill(0)
    }
}

internal fun Pointer.decodeSecret(size: Int): String {
    check(size in 1..MAX_SECRET_BYTES)
    val bytes = getByteArray(0, size)
    return try { bytes.decodeToString(throwOnInvalidSequence = true) } finally { bytes.fill(0) }
}
