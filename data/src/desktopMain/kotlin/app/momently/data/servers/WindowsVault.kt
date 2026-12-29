package app.momently.data.servers

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.WString
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary

private const val GENERIC = 1
private const val LOCAL_MACHINE = 2
private const val NOT_FOUND = 1168

// CREDENTIALW from wincred.h. FILETIME contains two DWORDs, also on 64-bit Windows.
@Structure.FieldOrder(
    "flags", "type", "target", "comment", "timeLow", "timeHigh", "size", "blob",
    "persist", "count", "attributes", "alias", "username",
)
internal class WindowsCredential(pointer: Pointer? = null) : Structure(pointer) {
    @JvmField var flags = 0
    @JvmField var type = GENERIC
    @JvmField var target: WString? = null
    @JvmField var comment: Pointer? = null
    @JvmField var timeLow = 0
    @JvmField var timeHigh = 0
    @JvmField var size = 0
    @JvmField var blob: Pointer? = null
    @JvmField var persist = LOCAL_MACHINE
    @JvmField var count = 0
    @JvmField var attributes: Pointer? = null
    @JvmField var alias: Pointer? = null
    @JvmField var username: WString? = null
}

private interface Credentials : StdCallLibrary {
    fun CredWriteW(credential: WindowsCredential, flags: Int): Boolean
    fun CredReadW(target: WString, type: Int, flags: Int, result: PointerByReference): Boolean
    fun CredDeleteW(target: WString, type: Int, flags: Int): Boolean
    fun CredFree(pointer: Pointer)
}

internal class WindowsVault : VaultStore {
    private val manager = Native.load("Advapi32", Credentials::class.java)
    private fun target(key: String) = WString("$VAULT_SERVICE/$key")

    override fun read(key: String): String? {
        val output = PointerByReference()
        if (!manager.CredReadW(target(key), GENERIC, 0, output)) {
            check(Native.getLastError() == NOT_FOUND)
            return null
        }
        val pointer = checkNotNull(output.value)
        return try {
            val credential = WindowsCredential(pointer).apply { read() }
            checkNotNull(credential.blob).decodeSecret(credential.size)
        } finally {
            manager.CredFree(pointer)
        }
    }

    override fun write(key: String, value: String) = value.withSecretBytes { bytes, length ->
        val credential = WindowsCredential()
        credential.target = target(key)
        credential.username = WString("Momently")
        credential.blob = bytes
        credential.size = length
        check(manager.CredWriteW(credential, 0))
    }

    override fun delete(key: String) {
        check(manager.CredDeleteW(target(key), GENERIC, 0) || Native.getLastError() == NOT_FOUND)
    }
}
